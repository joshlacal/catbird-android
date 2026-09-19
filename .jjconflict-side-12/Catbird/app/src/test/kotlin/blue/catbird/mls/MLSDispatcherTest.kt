package blue.catbird.mls

import blue.catbird.data.local.db.dao.PendingMessageDao
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class MLSDispatcherTest {

    @Test
    fun `assertMlsCallbackNotMainThread throws on main thread in debug mode`() {
        val exception = assertThrows(IllegalStateException::class.java) {
            assertMlsCallbackNotMainThread(
                isDebugBuild = true,
                isMainThread = true,
            )
        }
        assertEquals("MLSPlatformLayer called on main thread", exception.message)
    }

    @Test
    fun `assertMlsCallbackNotMainThread does not throw on background thread in debug mode`() {
        assertMlsCallbackNotMainThread(
            isDebugBuild = true,
            isMainThread = false,
        )
    }

    @Test
    fun `assertMlsCallbackNotMainThread does not throw on main thread in release mode`() {
        assertMlsCallbackNotMainThread(
            isDebugBuild = false,
            isMainThread = true,
        )
    }

    @Test
    fun `MLSImageCache offloads IO to ioDispatcher and crypto decryption to defaultDispatcher`() = runTest {
        val ioRecordingDispatcher = RecordingDispatcher("IO")
        val defaultRecordingDispatcher = RecordingDispatcher("Default")

        val rawPayload = "Decrypted image bytes".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(rawPayload)
        val sha256Hex = MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(ciphertext)
        )

        val blobReader = mockk<CanonicalBlobReader>()
        coEvery { blobReader.getBlob("test-blob-1") } returns ciphertext

        val imageCache = MLSImageCache(
            blobReader = blobReader,
            ioDispatcher = ioRecordingDispatcher,
            defaultDispatcher = defaultRecordingDispatcher,
        )

        val result = imageCache.getImageBytes(
            blobId = "test-blob-1",
            key = key,
            iv = iv,
            sha256Hex = sha256Hex,
        )

        assertArrayEquals(rawPayload, result)
        assertTrue("IO operations should run on ioDispatcher", ioRecordingDispatcher.invocationCount > 0)
        assertTrue("Crypto decryption should run on defaultDispatcher", defaultRecordingDispatcher.invocationCount > 0)
    }

    @Test
    fun `MLSImageSender offloads crypto encryption to defaultDispatcher and IO to ioDispatcher`() = runTest {
        val ioRecordingDispatcher = RecordingDispatcher("IO")
        val defaultRecordingDispatcher = RecordingDispatcher("Default")

        val mlsClient = mockk<MLSClient>()
        val mockOrchestrator = mockk<OrchestratorBridge>()
        every { mlsClient.getOrchestrator() } returns mockOrchestrator
        every { mlsClient.captureAccountOperation() } returns testMlsAccountOperation("did:plc:sender", orchestrator = mockOrchestrator)

        val mockResult = FfiSendResult(
            message = FfiMessage(
                id = "msg-123",
                conversationId = "convo-1",
                senderDid = "did:plc:sender",
                text = "caption",
                timestamp = "1000",
                epoch = 1u,
                sequenceNumber = 1u,
                isOwn = true,
                deliveryStatus = null,
                payloadJson = null,
            ),
            events = emptyList(),
        )
        every { mockOrchestrator.sendPayloadResultJson(any(), any()) } returns mockResult

        val blobUploader = mockk<CanonicalBlobUploader>()
        coEvery { blobUploader.upload(any()) } returns "blob-uploaded-id"

        val pendingMessageDao = mockk<PendingMessageDao>(relaxed = true)

        val sender = MLSImageSender(
            mlsClient = mlsClient,
            blobUploader = blobUploader,
            pendingMessageDao = pendingMessageDao,
            ioDispatcher = ioRecordingDispatcher,
            defaultDispatcher = defaultRecordingDispatcher,
        )

        val imageBytes = ByteArray(1024) { (it % 128).toByte() }

        sender.sendImage(
            conversationId = "convo-1",
            imageBytes = imageBytes,
            width = 200,
            height = 200,
            altText = "Sample alt",
            caption = "Sample caption",
        )

        coVerify { blobUploader.upload(any()) }
        coVerify { pendingMessageDao.insert(any()) }

        assertTrue("Crypto encryption should run on defaultDispatcher", defaultRecordingDispatcher.invocationCount > 0)
        assertTrue("Network upload and DB storage should run on ioDispatcher", ioRecordingDispatcher.invocationCount > 0)
    }

    private class RecordingDispatcher(
        val name: String,
    ) : CoroutineDispatcher() {
        var invocationCount = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            invocationCount++
            // Execute on Dispatchers.Default / IO backing pool
            Dispatchers.Default.dispatch(context, block)
        }
    }
}
