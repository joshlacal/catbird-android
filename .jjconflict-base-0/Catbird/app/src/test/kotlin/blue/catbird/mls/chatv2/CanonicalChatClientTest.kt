package blue.catbird.mls.chatv2

import blue.catbird.mls.CanonicalChatBindingUnavailableException
import blue.catbird.mls.CleanChatOperationFfi
import blue.catbird.mls.CleanChatPreparedRequestFfi
import blue.catbird.mls.DeviceAuthBindingStatus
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

    private class FakePreparer : CanonicalSignedRequestPreparer {
        val bindings = mutableListOf<blue.catbird.mls.CleanChatSigningContextFfi>()

        override fun prepare(
            binding: blue.catbird.mls.CleanChatSigningContextFfi,
            operation: CleanChatOperationFfi,
            bodyJson: ByteArray,
        ): CleanChatPreparedRequestFfi {
            bindings += binding
            return CleanChatPreparedRequestFfi(
                operation = operation,
                method = "POST",
                path = "/xrpc/blue.catbird.chat.sendMessage",
                authorization = null,
                dpop = null,
                body = "{\"signedRequest\":{}}".encodeToByteArray(),
            )
        }
    }

    private fun client(
        gateway: FakeGateway,
        gate: CleanChatGate = CleanChatGate(),
    ): CanonicalChatClient {
        val session = ChatDeviceSession(
            FakeStore(),
            gateway,
            gate,
            serverEnrollmentEvidence = { DeviceAuthBindingStatus(deviceId, 1, "2026-08-16T00:00:00Z") },
        )
        // A real proxied response echoes the signer thumbprint; without it the
        // gate stays closed even with enrollment evidence.
        session.observe(
            ChatGatewayResponse(
                status = 200,
                headers = mapOf(ChatWireContract.DPOP_JKT_HEADER to "thumb-abc"),
                body = "{}",
            )
        )
        return CanonicalChatClient(session)
    }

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
    fun `canonical writes carry the server enrolled device id, never the local identity`() = runBlocking {
        val localDeviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val serverDeviceId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))
        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String = localDeviceId
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = gateway,
            gate = CleanChatGate(),
            serverEnrollmentEvidence = {
                DeviceAuthBindingStatus(serverDeviceId, 1, "2026-08-16T00:00:00Z")
            },
        )
        val request1 = session.beginRequest(did)
        session.observe(
            ChatGatewayResponse(
                status = 200,
                headers = mapOf(ChatWireContract.DPOP_JKT_HEADER to "thumb-abc"),
                body = "{}",
            ),
            request1,
        )

        CanonicalChatClient(session).call(
            did = did,
            nsid = "blue.catbird.chat.sendMessage",
            method = "POST",
            body = "{}".encodeToByteArray(),
        )

        assertEquals(
            serverDeviceId,
            gateway.calls.single().headers[ChatWireContract.DEVICE_ID_HEADER],
        )
    }

    @Test
    fun `signed send uses the FFI binding snapshot and prepared wire body`() = runBlocking {
        val localDeviceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val serverDeviceId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}"))
        val preparer = FakePreparer()
        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String = localDeviceId
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = gateway,
            gate = CleanChatGate(),
            serverEnrollmentEvidence = {
                DeviceAuthBindingStatus(serverDeviceId, 1, "2026-08-16T00:00:00Z")
            },
            authGenerationFor = { 7L },
        )
        val request2 = session.beginRequest(did)
        session.observe(
            ChatGatewayResponse(
                status = 200,
                headers = mapOf(ChatWireContract.DPOP_JKT_HEADER to "thumb-abc"),
                body = "{}",
            ),
            request2,
        )

        CanonicalChatClient(session, preparer).callSigned(
            did = did,
            nsid = "blue.catbird.chat.sendMessage",
            operation = CleanChatOperationFfi.SEND_MESSAGE,
            bodyJson = "{\"actorDid\":\"$did\"}".encodeToByteArray(),
        )

        assertEquals(serverDeviceId, preparer.bindings.single().deviceId)
        assertEquals("thumb-abc", preparer.bindings.single().dpopJkt)
        assertEquals(7L, preparer.bindings.single().authGeneration)
        assertEquals(
            "{\"signedRequest\":{}}",
            gateway.calls.single().body?.decodeToString(),
        )
        assertEquals(serverDeviceId, gateway.calls.single().headers[ChatWireContract.DEVICE_ID_HEADER])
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
        // Enrollment evidence exists but no signer thumbprint has been observed
        // on a real proxied response, so the gate stays closed.
        val session = ChatDeviceSession(
            FakeStore(),
            gateway,
            gate,
            serverEnrollmentEvidence = { DeviceAuthBindingStatus(deviceId, 1, "2026-08-16T00:00:00Z") },
        )

        val thrown = runCatching {
            CanonicalChatClient(session).call(
                did = did,
                nsid = "blue.catbird.chat.sendMessage",
                method = "POST",
                body = "{}".encodeToByteArray(),
            )
        }.exceptionOrNull()

        assertTrue(thrown is CanonicalChatBindingUnavailableException)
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
