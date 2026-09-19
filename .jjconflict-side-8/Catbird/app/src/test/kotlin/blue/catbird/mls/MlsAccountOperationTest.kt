package blue.catbird.mls

import blue.catbird.data.local.db.dao.PendingMessageDao
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MlsAccountOperationTest {
    @Test fun `queued image encryption cannot upload or send under a replacement account`() = runTest {
        var current = "did:plc:alice"
        val oldRuntime = mockk<OrchestratorBridge>(relaxed = true)
        val operation = testMlsAccountOperation(current, orchestrator = oldRuntime) { check(current == "did:plc:alice") }
        val client = mockk<MLSClient> { every { captureAccountOperation() } returns operation }
        val uploader = mockk<CanonicalBlobUploader>()
        val pending = mockk<PendingMessageDao>(relaxed = true)
        val sender = MLSImageSender(client, uploader, pending, UnconfinedTestDispatcher(testScheduler),
            StandardTestDispatcher(testScheduler))
        val queued = async(UnconfinedTestDispatcher(testScheduler)) {
            runCatching { sender.sendImage("shared-conversation", byteArrayOf(1, 2, 3), 1, 1, null, "old account image") }
        }
        assertFalse(queued.isCompleted)
        current = "did:plc:bob"
        advanceUntilIdle()
        assertTrue(queued.await().exceptionOrNull() is OrchestratorBridgeException.NotAuthenticated)
        coVerify(exactly = 0) { uploader.upload(any()) }
        coVerify(exactly = 0) { pending.insert(any()) }
        verify(exactly = 0) { oldRuntime.sendPayloadResultJson(any(), any()) }
        verify(exactly = 0) { client.getOrchestrator() }
    }
}
