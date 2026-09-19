package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MLSBridgeContractTest {
    @Test
    fun `add member missing response preserves security relevant status and body`() {
        listOf(404, 409, 410, 423, 429).forEach { status ->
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
