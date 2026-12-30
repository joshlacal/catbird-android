package blue.catbird.feature.chat.voice

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.feature.chat.ConversationDetailViewModel
import blue.catbird.mls.MLSBlockCoordinator
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MLSImageSender
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.UploadedConversationAttachment
import blue.catbird.mls.VoicePrepareResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSendAccountOwnershipTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun independentChatClientSwitchBeforeRetryDropsClipAndEmitsAccountChangedError() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val appAccountDid = "did:plc:account-a"
                var chatClientDid: String? = appAccountDid
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val viewModel =
                    createViewModel(sdkManager, mockk(relaxed = true), dispatcher, { appAccountDid }) { chatClientDid }
                advanceUntilIdle()

                var prepareCalls = 0
                every { sdkManager.prepareVoiceMessage(any(), any()) } answers {
                    prepareCalls += 1
                    throw IOException("Initial prepare failure")
                }

                val pcmFile = createSilentPcmFile("chat_switch_before_retry.pcm")
                viewModel.sendVoiceMessage(RecordedVoiceClip(pcmFile, VOICE_SAMPLE_RATE_HZ, 2_000L))
                advanceUntilIdle()
                assertEquals(1, prepareCalls)
                assertTrue(viewModel.voiceSendState.value is VoiceRecordingState.SendFailed)

                chatClientDid = "did:plc:account-b"
                viewModel.retryFailedVoiceMessage()
                advanceUntilIdle()

                assertEquals("Chat client switch before retry must not call prepare", 1, prepareCalls)
                assertEquals(
                    VoiceRecordingState.Error(VoiceRecorderErrorReason.ACCOUNT_CHANGED),
                    viewModel.voiceSendState.value,
                )
                assertEquals(0L, viewModel.voiceMessageSentCount.value)
                assertNull(viewModel.retainedFailedVoiceClip())
                assertFalse(pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun independentChatClientSwitchAfterTappingRetryDropsClipBeforePrepare() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val appAccountDid = "did:plc:account-a"
                var chatClientDid: String? = appAccountDid
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val viewModel =
                    createViewModel(sdkManager, mockk(relaxed = true), dispatcher, { appAccountDid }) { chatClientDid }
                advanceUntilIdle()

                var prepareCalls = 0
                every { sdkManager.prepareVoiceMessage(any(), any()) } answers {
                    prepareCalls += 1
                    throw IOException("Initial prepare failure")
                }

                val pcmFile = createSilentPcmFile("chat_switch_after_tap.pcm")
                viewModel.sendVoiceMessage(RecordedVoiceClip(pcmFile, VOICE_SAMPLE_RATE_HZ, 2_000L))
                advanceUntilIdle()
                assertEquals(1, prepareCalls)
                assertTrue(viewModel.voiceSendState.value is VoiceRecordingState.SendFailed)

                viewModel.retryFailedVoiceMessage()
                assertEquals(VoiceRecordingState.Processing, viewModel.voiceSendState.value)
                chatClientDid = "did:plc:account-b"
                advanceUntilIdle()

                assertEquals("Chat client switch after tapping retry must not call prepare", 1, prepareCalls)
                assertEquals(
                    VoiceRecordingState.Error(VoiceRecorderErrorReason.ACCOUNT_CHANGED),
                    viewModel.voiceSendState.value,
                )
                assertEquals(0L, viewModel.voiceMessageSentCount.value)
                assertNull(viewModel.retainedFailedVoiceClip())
                assertFalse(pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun independentChatClientSwitchAfterPreparationStopsUploadAndDropsClip() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val appAccountDid = "did:plc:account-a"
                var chatClientDid: String? = appAccountDid
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val mlsClient = mockk<MLSClient>(relaxed = true)
                val viewModel =
                    createViewModel(sdkManager, mlsClient, dispatcher, { appAccountDid }) { chatClientDid }
                advanceUntilIdle()

                var prepareCalls = 0
                var uploadCalls = 0
                var sendPayloadCalls = 0
                every { sdkManager.prepareVoiceMessage(any(), any()) } answers {
                    prepareCalls += 1
                    if (prepareCalls == 1) throw IOException("Transient failure")
                    chatClientDid = "did:plc:account-b"
                    samplePreparedResult()
                }
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } answers {
                    uploadCalls += 1
                    sampleUploadedAttachment()
                }
                coEvery { mlsClient.sendPayloadJson(any(), any()) } answers {
                    sendPayloadCalls += 1
                    mockk(relaxed = true)
                }

                val pcmFile = createSilentPcmFile("chat_switch_after_prepare.pcm")
                viewModel.sendVoiceMessage(RecordedVoiceClip(pcmFile, VOICE_SAMPLE_RATE_HZ, 2_000L))
                advanceUntilIdle()
                assertTrue(viewModel.voiceSendState.value is VoiceRecordingState.SendFailed)

                viewModel.retryFailedVoiceMessage()
                advanceUntilIdle()

                assertEquals(2, prepareCalls)
                assertEquals("Upload must not run after chat client switches post-prepare", 0, uploadCalls)
                assertEquals("sendPayloadJson must not run after chat client switches post-prepare", 0, sendPayloadCalls)
                assertEquals(
                    VoiceRecordingState.Error(VoiceRecorderErrorReason.ACCOUNT_CHANGED),
                    viewModel.voiceSendState.value,
                )
                assertEquals(0L, viewModel.voiceMessageSentCount.value)
                assertFalse(pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun independentChatClientSwitchAfterUploadStopsSendPayloadAndDropsClip() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val appAccountDid = "did:plc:account-a"
                var chatClientDid: String? = appAccountDid
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val mlsClient = mockk<MLSClient>(relaxed = true)
                val viewModel =
                    createViewModel(sdkManager, mlsClient, dispatcher, { appAccountDid }) { chatClientDid }
                advanceUntilIdle()

                var attempt = 0
                var uploadCalls = 0
                var sendPayloadCalls = 0
                every { sdkManager.prepareVoiceMessage(any(), any()) } answers {
                    attempt += 1
                    samplePreparedResult()
                }
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } answers {
                    uploadCalls += 1
                    if (attempt == 1) throw IOException("Transient upload failure")
                    chatClientDid = "did:plc:account-b"
                    sampleUploadedAttachment()
                }
                coEvery { mlsClient.sendPayloadJson(any(), any()) } answers {
                    sendPayloadCalls += 1
                    mockk(relaxed = true)
                }

                val pcmFile = createSilentPcmFile("chat_switch_after_upload.pcm")
                viewModel.sendVoiceMessage(RecordedVoiceClip(pcmFile, VOICE_SAMPLE_RATE_HZ, 2_000L))
                advanceUntilIdle()
                assertTrue(viewModel.voiceSendState.value is VoiceRecordingState.SendFailed)

                viewModel.retryFailedVoiceMessage()
                advanceUntilIdle()

                assertEquals(2, attempt)
                assertEquals(2, uploadCalls)
                assertEquals("sendPayloadJson must not run after chat client switches post-upload", 0, sendPayloadCalls)
                assertEquals(
                    VoiceRecordingState.Error(VoiceRecorderErrorReason.ACCOUNT_CHANGED),
                    viewModel.voiceSendState.value,
                )
                assertEquals(0L, viewModel.voiceMessageSentCount.value)
                assertFalse(pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun canonicalDidComparisonMatchesEquivalentSessionAndChatClientDidsOnRetry() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val mlsClient = mockk<MLSClient>(relaxed = true)
                val viewModel =
                    createViewModel(
                        sdkManager = sdkManager,
                        mlsClient = mlsClient,
                        dispatcher = dispatcher,
                        activeAccountDidProvider = { "DID:PLC:accounta" },
                        chatClientDidProvider = { "did:plc:accounta#atproto" },
                    )
                advanceUntilIdle()

                var prepareCalls = 0
                every { sdkManager.prepareVoiceMessage(any(), any()) } answers {
                    prepareCalls += 1
                    if (prepareCalls == 1) throw IOException("Transient")
                    samplePreparedResult()
                }
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } returns sampleUploadedAttachment()
                coEvery { mlsClient.sendPayloadJson(any(), any()) } returns mockk(relaxed = true)

                val pcmFile = createSilentPcmFile("canonical_did_retry.pcm")
                viewModel.sendVoiceMessage(
                    RecordedVoiceClip(
                        pcmFile = pcmFile,
                        sampleRate = VOICE_SAMPLE_RATE_HZ,
                        durationMs = 1_500L,
                        ownerAccountDid = "did:plc:accounta#device1",
                        conversationId = "convo-1",
                    ),
                )
                advanceUntilIdle()
                assertTrue(viewModel.voiceSendState.value is VoiceRecordingState.SendFailed)

                viewModel.retryFailedVoiceMessage()
                advanceUntilIdle()

                assertEquals(2, prepareCalls)
                assertEquals(VoiceRecordingState.Idle, viewModel.voiceSendState.value)
                assertEquals(1L, viewModel.voiceMessageSentCount.value)
                assertFalse(pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun lateSuccessCallbackAfterAccountChangeDiscardsSentCountIncrementWhileCleaningUpFile() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                var activeAccountDid: String? = "did:plc:account-a"
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val mlsClient = mockk<MLSClient>(relaxed = true)
                val viewModel =
                    createViewModel(sdkManager, mlsClient, dispatcher, { activeAccountDid }) { activeAccountDid }
                advanceUntilIdle()

                every { sdkManager.prepareVoiceMessage(any(), any()) } returns samplePreparedResult()
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } returns sampleUploadedAttachment()
                coEvery { mlsClient.sendPayloadJson(any(), any()) } answers {
                    activeAccountDid = "did:plc:account-b"
                    mockk(relaxed = true)
                }

                val vmFile = createSilentPcmFile("late_success_vm.pcm")
                viewModel.sendVoiceMessage(RecordedVoiceClip(vmFile, VOICE_SAMPLE_RATE_HZ, 1_800L))
                advanceUntilIdle()

                assertEquals(0L, viewModel.voiceMessageSentCount.value)
                assertEquals(VoiceRecordingState.Idle, viewModel.voiceSendState.value)
                assertFalse("PCM file must still be deleted after late success callback", vmFile.exists())

                var controllerAccountDid = "did:plc:account-a"
                val controller =
                    VoiceSendController(
                        scope = CoroutineScope(dispatcher),
                        conversationId = "convo-1",
                        currentAccountDid = { controllerAccountDid },
                        performSend = {
                            controllerAccountDid = "did:plc:account-b"
                            VoiceSendOutcome.Sent
                        },
                    )
                val controllerFile = createSilentPcmFile("late_success_controller.pcm")
                assertTrue(controller.send(RecordedVoiceClip(controllerFile, VOICE_SAMPLE_RATE_HZ, 1_800L)))
                advanceUntilIdle()

                assertEquals(0L, controller.sentCount.value)
                assertEquals(VoiceRecordingState.Idle, controller.state.value)
                assertFalse(controllerFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    private fun createViewModel(
        sdkManager: MlsSdkManager,
        mlsClient: MLSClient,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        activeAccountDidProvider: () -> String?,
        chatClientDidProvider: () -> String?,
    ): ConversationDetailViewModel {
        val sessionManager = mockk<SessionManager>(relaxed = true)
        every { sessionManager.getSession() } answers {
            activeAccountDidProvider()?.let { didValue ->
                mockk(relaxed = true) { every { did } returns didValue }
            }
        }
        every { sdkManager.currentDidOrNull() } answers { chatClientDidProvider() }
        every { sdkManager.observeMessages(any()) } returns emptyFlow()
        every { sdkManager.observeConversation(any()) } returns emptyFlow()
        every { sdkManager.observeReactions(any()) } returns emptyFlow()
        every { sdkManager.observeConversationSecurityNotices(any()) } returns emptyFlow()
        every { sdkManager.getConversationSnapshot(any()) } returns null
        return ConversationDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to "convo-1")),
            mlsSdkManager = sdkManager,
            sessionManager = sessionManager,
            messageProcessor = mockk<MLSMessageProcessor>(relaxed = true),
            mlsClient = mlsClient,
            mlsImageSender = mockk<MLSImageSender>(relaxed = true),
            mlsImageCache = mockk<MLSImageCache>(relaxed = true),
            blockCoordinator = mockk<MLSBlockCoordinator>(relaxed = true),
            moderationRepository = mockk<ModerationRepository>(relaxed = true),
            ioDispatcher = dispatcher,
            applicationScope = CoroutineScope(dispatcher),
        )
    }

    private fun createSilentPcmFile(name: String): File =
        tempFolder.newFile(name).apply {
            writeBytes(ByteArray(1_024))
        }

    private fun samplePreparedResult(): VoicePrepareResult =
        VoicePrepareResult(
            opusData = byteArrayOf(1, 2, 3, 4),
            encryptedBlob = byteArrayOf(5, 6, 7, 8),
            key = ByteArray(32) { 1 },
            iv = ByteArray(12) { 2 },
            sha256 = "deadbeef",
            durationMs = 2_400u,
            waveform = listOf(0.2f, 0.8f),
            size = 4u,
        )

    private fun sampleUploadedAttachment(): UploadedConversationAttachment =
        UploadedConversationAttachment(
            locator = "at://did:plc:alice/space/1|did:plc:alice|bafy123",
            spaceUri = "at://did:plc:alice/space/1",
            repoDid = "did:plc:alice",
            cid = "bafy123",
            rkey = "1",
            symmetricKey = ByteArray(32) { 1 },
            iv = ByteArray(12) { 2 },
            ciphertextSha256 = ByteArray(32) { 3 },
            ciphertextSize = 128u,
            mimeType = VOICE_CONTENT_TYPE,
        )
}
