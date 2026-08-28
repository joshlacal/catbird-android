package blue.catbird.mls

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MLSPlatformLayerGroupInfoTest {

    @Test
    fun `requireGroupInfoBytes throws ServerException for non-200 response`() {
        val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
            requireGroupInfoBytes(
                convoId = "convo-1",
                responseCode = 500,
                errorBody = "server exploded",
                groupInfoBytes = byteArrayOf(1, 2, 3),
            )
        }

        assertEquals(500, error.status.toInt())
        assertEquals("server exploded", error.body)
    }

    @Test
    fun `requireGroupInfoBytes throws 404 ServerException for missing group info`() {
        val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
            requireGroupInfoBytes(
                convoId = "convo-1",
                responseCode = 200,
                errorBody = null,
                groupInfoBytes = null,
            )
        }

        assertEquals(404, error.status.toInt())
        assertEquals("No GroupInfo available for convo convo-1", error.body)
    }

    @Test
    fun `requireGroupInfoBytes throws 404 ServerException for empty group info`() {
        val error = assertThrows(OrchestratorBridgeException.ServerException::class.java) {
            requireGroupInfoBytes(
                convoId = "convo-1",
                responseCode = 200,
                errorBody = null,
                groupInfoBytes = ByteArray(0),
            )
        }

        assertEquals(404, error.status.toInt())
        assertEquals("No GroupInfo available for convo convo-1", error.body)
    }

    @Test
    fun `requireGroupInfoBytes returns valid group info bytes`() {
        val bytes = byteArrayOf(0x00, 0x01, 0x02, 0x03)

        assertArrayEquals(
            bytes,
            requireGroupInfoBytes(
                convoId = "convo-1",
                responseCode = 200,
                errorBody = null,
                groupInfoBytes = bytes,
            ),
        )
    }
}
