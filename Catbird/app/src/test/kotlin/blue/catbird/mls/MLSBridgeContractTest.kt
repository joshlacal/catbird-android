package blue.catbird.mls

import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MLSBridgeContractTest {

    @Test
    fun `separate orchestrator is initialized exactly once for its user`() {
        val orchestrator = mockk<OrchestratorBridge>(relaxUnitFun = true)

        initializeOrchestratorForUser(orchestrator, "did:plc:alice")

        verify(exactly = 1) { orchestrator.initialize("did:plc:alice") }
    }

    @Test
    fun `missing add response preserves typed server status and body`() {
        listOf(404, 409, 410, 429).forEach { status ->
            val body = "{\"error\":\"status-$status\"}"
            val error = runCatching {
                requireMlsResponseData<Any>(status, body, null)
            }.exceptionOrNull()

            assertTrue(error is OrchestratorBridgeException.ServerException)
            error as OrchestratorBridgeException.ServerException
            assertEquals(status, error.status.toInt())
            assertEquals(body, error.body)
        }
    }
}
