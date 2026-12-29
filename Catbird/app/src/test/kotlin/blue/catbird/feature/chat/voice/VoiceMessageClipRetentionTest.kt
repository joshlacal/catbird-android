package blue.catbird.feature.chat.voice

import android.content.Context
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.UploadedConversationAttachment
import blue.catbird.mls.VoicePrepareResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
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
            val prepared =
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
            val uploaded =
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
            assertTrue("VoiceMessageSender must leave cleanup ownership to VoiceMessageRecorder", pcmFile.exists())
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

    @Test
    fun recorderRetainsClipAcrossFailureAndDeletesOnSendComplete() {
        val recorder = createRecorder()
        val pcmFile = createDummyPcmFile("complete_clip.pcm")
        val clip = RecordedVoiceClip(pcmFile = pcmFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 2_000L)

        recorder.adoptClipForReviewForTest(clip, waveformSamples = listOf(0.3f, 0.7f))
        assertTrue(recorder.state.value is VoiceRecordingState.Reviewing)
        assertEquals(clip, recorder.retainedClip())

        val clipForSend = recorder.beginSendFromReview()
        assertNotNull(clipForSend)
        assertEquals(VoiceRecordingState.Processing, recorder.state.value)

        recorder.markSendFailed("Connection lost")
        val failed = recorder.state.value as VoiceRecordingState.SendFailed
        assertEquals("Connection lost", failed.errorMessage)
        assertTrue("PCM file must survive transient send failure", pcmFile.exists())
        assertNotNull(recorder.retainedClip())

        val clipForRetry = recorder.beginRetrySend()
        assertEquals(clip, clipForRetry)
        assertEquals(VoiceRecordingState.Processing, recorder.state.value)

        recorder.markSendComplete()
        assertEquals(VoiceRecordingState.Idle, recorder.state.value)
        assertNull(recorder.retainedClip())
        assertFalse("PCM file must be deleted on markSendComplete", pcmFile.exists())
    }

    @Test
    fun recorderDeletesClipOnDiscardFromReviewingAndSendFailed() {
        val recorder = createRecorder()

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

        val failedFile = createDummyPcmFile("discard_failed.pcm")
        recorder.adoptClipForReviewForTest(
            RecordedVoiceClip(pcmFile = failedFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 1_500L),
        )
        assertNotNull(recorder.beginSendFromReview())
        recorder.markSendFailed("Offline")
        assertTrue(failedFile.exists())

        recorder.cancel()
        assertEquals(VoiceRecordingState.Idle, recorder.state.value)
        assertNull(recorder.retainedClip())
        assertFalse("PCM file must be deleted on cancel/dispose from SendFailed", failedFile.exists())
    }

    private fun createRecorder(): VoiceMessageRecorder {
        val appContext = mockk<Context>()
        val cacheDir = tempFolder.newFolder("cache")
        io.mockk.every { appContext.applicationContext } returns appContext
        io.mockk.every { appContext.cacheDir } returns cacheDir
        return VoiceMessageRecorder(
            context = appContext,
            scope = TestScope(),
        )
    }

    private fun createDummyPcmFile(name: String): File =
        tempFolder.newFile(name).apply {
            writeBytes(ByteArray(1_024) { 0x11 })
        }
}
