package blue.catbird.mls.chatv2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalChatClientTest {

    private val did = "did:plc:abcdefghijklmnopqrstuvwx"
    private val deviceId = DEVICE_ID

    private class FakeStore : ChatDeviceIdentityStore {
        override fun deviceIdFor(did: String): String? = DEVICE_ID
        override fun saveDeviceId(did: String, deviceId: String) = Unit
    }

    private class FakeGateway(
        private val response: ChatGatewayResponse,
    ) : ChatGatewayClient {
        val calls = mutableListOf<ChatGatewayRequest>()

        override suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse {
            calls += request
            return response
        }
    }

    private fun client(
        gateway: FakeGateway,
        gate: CleanChatGate = CleanChatGate().apply { markCapable(deviceId) },
    ): CanonicalChatClient = CanonicalChatClient(ChatDeviceSession(FakeStore(), gateway, gate))

    @Test
    fun `canonical calls use the canonical NSID and device binding`() = runBlocking {
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))

        client(gateway).call(
            did = did,
            nsid = "blue.catbird.chat.getConversations",
            method = "GET",
        )

        assertEquals(1, gateway.calls.size)
        assertEquals("blue.catbird.chat.getConversations", gateway.calls.single().nsid)
        assertEquals("GET", gateway.calls.single().method)
        assertEquals(
            deviceId,
            gateway.calls.single().headers[ChatWireContract.DEVICE_ID_HEADER],
        )
    }

    @Test
    fun `legacy namespace is rejected before it can reach the transport`() = runBlocking {
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))

        val thrown = runCatching {
            client(gateway).call(did, "blue.catbird.mlsChat.getConvos", "GET")
        }.exceptionOrNull()

        assertTrue(thrown is CanonicalChatRequestException)
        assertEquals(0, gateway.calls.size)
    }

    @Test
    fun `socket endpoint cannot be accidentally proxied`() = runBlocking {
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))

        val thrown = runCatching {
            client(gateway).call(did, "blue.catbird.chat.subscribeEvents", "GET")
        }.exceptionOrNull()

        assertTrue(thrown is CanonicalChatRequestException)
        assertEquals(0, gateway.calls.size)
    }

    @Test
    fun `a blocked capability prevents canonical writes and leaves state unchanged`() = runBlocking {
        val gate = CleanChatGate()
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))

        val thrown = runCatching {
            client(gateway, gate).call(
                did = did,
                nsid = "blue.catbird.chat.sendMessage",
                method = "POST",
                body = "{}".encodeToByteArray(),
            )
        }.exceptionOrNull()

        assertTrue(thrown is CanonicalChatCapabilityException)
        assertFalse(gate.isSendAllowed())
        assertEquals(0, gateway.calls.size)
    }
    @Test
    fun `subscription ticket mint is reachable before clean chat write capability`() = runBlocking {
        val gate = CleanChatGate()
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))

        client(gateway, gate).call(
            did = did,
            nsid = "blue.catbird.chat.getSubscriptionTicket",
            method = "POST",
            body = "{}".encodeToByteArray(),
        )

        assertEquals(1, gateway.calls.size)
        assertEquals("blue.catbird.chat.getSubscriptionTicket", gateway.calls.single().nsid)
    }


    @Test
    fun `cutover refusal closes the gate and preserves protocol error for UX`() = runBlocking {
        val gate = CleanChatGate().apply { markCapable(deviceId) }
        val gateway = FakeGateway(
            ChatGatewayResponse(
                status = 400,
                headers = emptyMap(),
                body = """{"error":"CutoverRequired","message":"upgrade required"}""",
            )
        )

        val thrown = runCatching {
            client(gateway, gate).call(
                did = did,
                nsid = "blue.catbird.chat.sendMessage",
                method = "POST",
                body = "{}".encodeToByteArray(),
            )
        }.exceptionOrNull()

        assertTrue(thrown is ChatGatewayException)
        assertEquals(
            CleanChatCapability.Blocked(BlockReason.SERVER_NOT_CUT_OVER),
            gate.capability(),
        )
        assertEquals("CutoverRequired", (thrown as ChatGatewayException).error.errorName)
    }

    private companion object {
        const val DEVICE_ID = "e9a27f41-d4a6-4507-8687-b921733ec41a"
    }
}
