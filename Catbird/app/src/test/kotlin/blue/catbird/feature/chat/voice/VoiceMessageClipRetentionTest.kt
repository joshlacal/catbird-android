package blue.catbird.feature.chat.voice

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.MessageEntity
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceMessageClipRetentionTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sendVoiceMessageResultRetainsPcmFileOnPrepareUploadAndDeliveryFailuresThenSucceedsOnRetry() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val pcmFile = createDummyPcmFile("retry_clip.pcm")
            val sdkManager = mockk<MlsSdkManager>()
            val mlsClient = mockk<MLSClient>()
            val prepared = samplePreparedResult()
            val uploaded = sampleUploadedAttachment()
            val deliveredMessage = mockk<MessageEntity>(relaxed = true)

            every { sdkManager.prepareVoiceMessage(any(), any()) } throws IOException("Opus encode failed")
            assertTrue(sendOnce(sdkManager, mlsClient, pcmFile, dispatcher).isFailure)
            assertTrue("PCM file must be retained after prepareVoiceMessage failure", pcmFile.exists())

            every { sdkManager.prepareVoiceMessage(any(), any()) } returns prepared
            every { sdkManager.uploadConversationAttachment(any(), any(), any()) } throws IOException("Upload dropped")
            assertTrue(sendOnce(sdkManager, mlsClient, pcmFile, dispatcher).isFailure)
            assertTrue("PCM file must be retained after upload failure", pcmFile.exists())

            every { sdkManager.uploadConversationAttachment(any(), any(), any()) } returns uploaded
            coEvery { mlsClient.sendPayloadJson(any(), any()) } throws IOException("MLS send failed")
            assertTrue(sendOnce(sdkManager, mlsClient, pcmFile, dispatcher).isFailure)
            assertTrue("PCM file must be retained after sendPayloadJson failure", pcmFile.exists())

            coEvery { mlsClient.sendPayloadJson(any(), any()) } returns deliveredMessage
            assertTrue(sendOnce(sdkManager, mlsClient, pcmFile, dispatcher).isSuccess)
            assertTrue("VoiceMessageSender must leave cleanup ownership to caller", pcmFile.exists())
        }

    @Test
    fun inFlightSendSurvivesScreenDisposalAndRecreationWhilePreparationPausedThenDeletesOnSuccess() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val mlsClient = mockk<MLSClient>(relaxed = true)
                val viewModel = createConversationViewModel(sdkManager, mlsClient, dispatcher)
                advanceUntilIdle()

                val pcmFile = createDummyPcmFile("rotate_success_clip.pcm")
                val recorderBeforeRotation = createRecorder("cache_before_rotate")
                recorderBeforeRotation.adoptClipForReviewForTest(
                    RecordedVoiceClip(pcmFile = pcmFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 2_000L),
                    waveformSamples = listOf(0.3f, 0.7f),
                )

                var prepareSawExistingFile = false
                every { sdkManager.prepareVoiceMessage(pcmFile.absolutePath, any()) } answers {
                    val file = File(firstArg<String>())
                    prepareSawExistingFile = file.exists() && file.length() > 0L
                    samplePreparedResult()
                }
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } returns sampleUploadedAttachment()
                coEvery { mlsClient.sendPayloadJson(any(), any()) } returns mockk(relaxed = true)

                val handedOffClip = recorderBeforeRotation.takeClipForSend()
                assertNotNull(handedOffClip)
                assertEquals(VoiceRecordingState.Idle, recorderBeforeRotation.state.value)
                assertNull(recorderBeforeRotation.retainedClip())

                // Launch send in viewModelScope, leaving preparation paused on the I/O dispatcher.
                viewModel.sendVoiceMessage(handedOffClip!!)
                assertEquals(VoiceRecordingState.Processing, viewModel.voiceSendState.value)

                // Simulate screen disposal (e.g., rotation) before prepareVoiceMessage opens the file.
                recorderBeforeRotation.cancel()
                assertTrue("Screen disposal must not delete in-flight PCM file", pcmFile.exists())
                assertEquals(VoiceRecordingState.Processing, viewModel.voiceSendState.value)

                // Simulate screen recreation: new recorder starts Idle while ViewModel remains Processing.
                val recorderAfterRotation = createRecorder("cache_after_rotate")
                assertEquals(VoiceRecordingState.Idle, recorderAfterRotation.state.value)
                assertEquals(VoiceRecordingState.Processing, viewModel.voiceSendState.value)

                // Resume preparation and allow upload + send to finish.
                advanceUntilIdle()

                assertTrue("prepareVoiceMessage must observe intact PCM file after disposal", prepareSawExistingFile)
                assertEquals(VoiceRecordingState.Idle, viewModel.voiceSendState.value)
                assertEquals(1L, viewModel.voiceMessageSentCount.value)
                assertNull(viewModel.retainedFailedVoiceClip())
                assertFalse("PCM file must be deleted once in-flight send completes", pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun inFlightSendFailureAcrossScreenDisposalAndRecreationAllowsRetryAndDeletesDeterministically() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            try {
                val sdkManager = mockk<MlsSdkManager>(relaxed = true)
                val mlsClient = mockk<MLSClient>(relaxed = true)
                val viewModel = createConversationViewModel(sdkManager, mlsClient, dispatcher)
                advanceUntilIdle()

                val pcmFile = createDummyPcmFile("rotate_retry_clip.pcm")
                val recorderBeforeRotation = createRecorder("cache_retry_before")
                recorderBeforeRotation.adoptClipForReviewForTest(
                    RecordedVoiceClip(pcmFile = pcmFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 2_400L),
                    waveformSamples = listOf(0.25f, 0.85f),
                )

                every { sdkManager.prepareVoiceMessage(pcmFile.absolutePath, any()) } returns samplePreparedResult()
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } throws
                    IOException("Connection lost")

                val handedOffClip = recorderBeforeRotation.takeClipForSend()
                assertNotNull(handedOffClip)
                viewModel.sendVoiceMessage(handedOffClip!!)

                // Dispose old screen and recreate while preparation is paused.
                recorderBeforeRotation.cancel()
                val recorderAfterRotation = createRecorder("cache_retry_after")
                assertEquals(VoiceRecordingState.Idle, recorderAfterRotation.state.value)
                assertTrue("PCM file must survive disposal while in-flight", pcmFile.exists())

                // Resume preparation -> upload fails -> recreated screen observes SendFailed with retained clip.
                advanceUntilIdle()
                val failed = viewModel.voiceSendState.value as VoiceRecordingState.SendFailed
                assertEquals(2_400L, failed.durationMs)
                assertEquals(listOf(0.25f, 0.85f), failed.waveformSamples)
                assertEquals(pcmFile, viewModel.retainedFailedVoiceClip()?.pcmFile)
                assertTrue("PCM file must be retained for retry on SendFailed", pcmFile.exists())

                // Retry succeeds -> PCM file is deterministically deleted.
                every { sdkManager.uploadConversationAttachment(any(), any(), any()) } returns sampleUploadedAttachment()
                coEvery { mlsClient.sendPayloadJson(any(), any()) } returns mockk(relaxed = true)

                viewModel.retryFailedVoiceMessage()
                assertEquals(VoiceRecordingState.Processing, viewModel.voiceSendState.value)
                advanceUntilIdle()

                assertEquals(VoiceRecordingState.Idle, viewModel.voiceSendState.value)
                assertEquals(1L, viewModel.voiceMessageSentCount.value)
                assertNull(viewModel.retainedFailedVoiceClip())
                assertFalse("PCM file must be deleted after retry succeeds", pcmFile.exists())
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun inFlightSendCancelledOrClearedBeforeAndDuringPreparationDeletesPcmFileDeterministically() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val pausedGate = CompletableDeferred<VoiceSendOutcome>()
            val controller =
                VoiceSendController(
                    scope = CoroutineScope(dispatcher),
                    performSend = { pausedGate.await() },
                )

            // Case 1: cleared while preparation is paused mid-flight.
            val midFlightFile = createDummyPcmFile("cancel_mid_flight.pcm")
            assertTrue(
                controller.send(
                    RecordedVoiceClip(pcmFile = midFlightFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 1_500L),
                ),
            )
            runCurrent()
            assertEquals(VoiceRecordingState.Processing, controller.state.value)
            assertTrue(midFlightFile.exists())

            controller.clear()
            advanceUntilIdle()
            assertEquals(VoiceRecordingState.Idle, controller.state.value)
            assertFalse("PCM file must be deleted when in-flight send is cleared", midFlightFile.exists())

            // Case 2: cleared before coroutine even starts executing (queued on dispatcher).
            var queuedPerformSendCalled = false
            val queuedController =
                VoiceSendController(
                    scope = CoroutineScope(dispatcher),
                    performSend = {
                        queuedPerformSendCalled = true
                        VoiceSendOutcome.Sent
                    },
                )
            val queuedFile = createDummyPcmFile("cancel_queued.pcm")
            assertTrue(
                queuedController.send(
                    RecordedVoiceClip(pcmFile = queuedFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 1_500L),
                ),
            )
            assertTrue(queuedFile.exists())
            queuedController.clear()
            advanceUntilIdle()
            assertFalse("Queued send must not run performSend after clear", queuedPerformSendCalled)
            assertEquals(VoiceRecordingState.Idle, queuedController.state.value)
            assertFalse("PCM file must be deleted when queued send is cancelled before dispatch", queuedFile.exists())
        }

    @Test
    fun reviewAndRetryDiscardOrClearCleanupIsDeterministic() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val recorder = createRecorder("cache_review_discard")

            val reviewFile = createDummyPcmFile("discard_review.pcm")
            recorder.adoptClipForReviewForTest(
                RecordedVoiceClip(pcmFile = reviewFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 1_500L),
                isMaxDurationReached = true,
            )
            val reviewing = recorder.state.value as VoiceRecordingState.Reviewing
            assertTrue(reviewing.isMaxDurationReached)

            recorder.discard()
            assertEquals(VoiceRecordingState.Idle, recorder.state.value)
            assertNull(recorder.retainedClip())
            assertFalse("PCM file must be deleted on discard from Reviewing", reviewFile.exists())

            val disposedReviewFile = createDummyPcmFile("dispose_review.pcm")
            recorder.adoptClipForReviewForTest(
                RecordedVoiceClip(pcmFile = disposedReviewFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 1_500L),
            )
            recorder.cancel()
            assertFalse("PCM file must be deleted on screen dispose from Reviewing", disposedReviewFile.exists())

            // Retry discard cleanup in VoiceSendController.
            val failedFile = createDummyPcmFile("discard_failed.pcm")
            val controller =
                VoiceSendController(
                    scope = CoroutineScope(dispatcher),
                    performSend = { VoiceSendOutcome.Failed("Offline") },
                )
            assertTrue(
                controller.send(
                    RecordedVoiceClip(pcmFile = failedFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 1_500L),
                ),
            )
            advanceUntilIdle()
            assertTrue(controller.state.value is VoiceRecordingState.SendFailed)
            assertTrue(failedFile.exists())

            controller.discard()
            assertEquals(VoiceRecordingState.Idle, controller.state.value)
            assertNull(controller.retainedClip())
            assertFalse("PCM file must be deleted on discard from SendFailed", failedFile.exists())

            // ViewModel clear cleanup from SendFailed.
            val clearedFailedFile = createDummyPcmFile("clear_failed.pcm")
            assertTrue(
                controller.send(
                    RecordedVoiceClip(
                        pcmFile = clearedFailedFile,
                        sampleRate = VOICE_SAMPLE_RATE_HZ,
                        durationMs = 1_500L,
                    ),
                ),
            )
            advanceUntilIdle()
            assertTrue(clearedFailedFile.exists())

            controller.clear()
            assertEquals(VoiceRecordingState.Idle, controller.state.value)
            assertNull(controller.retainedClip())
            assertFalse("PCM file must be deleted on clear from SendFailed", clearedFailedFile.exists())
        }

    private suspend fun sendOnce(
        sdkManager: MlsSdkManager,
        mlsClient: MLSClient,
        pcmFile: File,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): Result<MessageEntity> =
        sendVoiceMessageResult(
            sdkManager = sdkManager,
            mlsClient = mlsClient,
            conversationId = "convo-1",
            pcmFile = pcmFile,
            sampleRate = VOICE_SAMPLE_RATE_HZ,
            replyTo = null,
            ioDispatcher = dispatcher,
        )

    private fun createConversationViewModel(
        sdkManager: MlsSdkManager,
        mlsClient: MLSClient,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): ConversationDetailViewModel {
        val sessionManager = mockk<SessionManager>(relaxed = true)
        every { sessionManager.getSession() } returns
            mockk(relaxed = true) {
                every { did } returns "did:plc:me"
            }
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

    private fun createRecorder(folderName: String = "cache"): VoiceMessageRecorder {
        val appContext = mockk<Context>()
        val cacheDir = tempFolder.newFolder(folderName)
        every { appContext.applicationContext } returns appContext
        every { appContext.cacheDir } returns cacheDir
        return VoiceMessageRecorder(
            context = appContext,
            scope = TestScope(),
        )
    }

    private fun createDummyPcmFile(name: String): File =
        tempFolder.newFile(name).apply {
            writeBytes(ByteArray(1_024) { 0x11 })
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
