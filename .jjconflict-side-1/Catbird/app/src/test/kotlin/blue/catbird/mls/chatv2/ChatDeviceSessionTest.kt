package blue.catbird.mls.chatv2

import blue.catbird.mls.CanonicalChatBindingUnavailableException
import blue.catbird.mls.DeviceAuthBindingStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDeviceSessionTest {
    private companion object {
        const val DEVICE_ID = "e9a27f41-d4a6-4507-8687-b921733ec41a"
    }


    private val did = "did:plc:abcdefghijklmnopqrstuvwx"

    private class FakeStore(var stored: MutableMap<String, String> = mutableMapOf()) :
        ChatDeviceIdentityStore {
        override fun deviceIdFor(did: String): String? = stored[did]
        override fun saveDeviceId(did: String, deviceId: String) {
            stored[did] = deviceId
        }
    }

    private class FakeGateway(private val response: ChatGatewayResponse) : ChatGatewayClient {
        val calls = mutableListOf<ChatGatewayRequest>()
        override suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse {
            calls += request
            return response
        }
    }

    private fun session(
        store: ChatDeviceIdentityStore = FakeStore(),
        gateway: ChatGatewayClient = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
        gate: CleanChatGate = CleanChatGate(),
        evidence: (String) -> DeviceAuthBindingStatus? = { null },
    ) = ChatDeviceSession(store, gateway, gate, evidence)

    @Test
    fun `a device id is minted once and then reused`() {
        val store = FakeStore()
        val session = session(store)
        val first = session.deviceId(did)
        assertTrue(CanonicalUuid.isValid(first))
        assertEquals(first, session.deviceId(did))
        assertEquals(first, store.stored[did])
    }

    @Test
    fun `a non-canonical stored device id is replaced, not carried forward`() {
        val store = FakeStore(mutableMapOf(did to "GARBAGE"))
        val minted = session(store).deviceId(did)
        assertTrue(CanonicalUuid.isValid(minted))
        assertEquals(minted, store.stored[did])
    }

    @Test
    fun `every request has empty headers on standard auth`() {
        val session = session()
        val headers = session.requestHeaders(did)
        assertTrue(headers.isEmpty())
    }
    @Test
    fun `overlapping A and B responses retain immutable DID attribution`() {
        val store = FakeStore()
        val revisions = mutableMapOf("did:plc:alice" to "session-a", "did:plc:bob" to "session-b")
        val session = ChatDeviceSession(
            identityStore = store,
            gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
            gate = CleanChatGate(),
            sessionRevisionFor = { revisions[it] },
        )
        val requestA = session.beginRequest("did:plc:alice")
        val requestB = session.beginRequest("did:plc:bob")

        session.observe(ChatGatewayResponse(200, emptyMap(), "{}"), requestB)
        session.observe(ChatGatewayResponse(200, emptyMap(), "{}"), requestA)
        assertEquals("did:plc:alice", requestA.did)
        assertEquals("did:plc:bob", requestB.did)
    }

    @Test
    fun `response from a previous session revision is rejected`() {
        val revisions = mutableMapOf(did to "session-a")
        val session = ChatDeviceSession(
            identityStore = FakeStore(),
            gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
            gate = CleanChatGate(),
            sessionRevisionFor = { revisions[it] },
        )
        val request = session.beginRequest(did)
        revisions[did] = "session-b"

        val thrown = runCatching {
            session.observe(
                ChatGatewayResponse(200, emptyMap(), "{}"),
                request,
            )
        }.exceptionOrNull()
        assertTrue(thrown is CanonicalChatBindingUnavailableException)
    }


    @Test
    fun `subscribeEvents is never proxied`() {
        assertEquals(
            ChatRoute.DirectToDeliveryService,
            session().route("blue.catbird.chat.subscribeEvents", "GET"),
        )
    }

    @Test
    fun `an unknown nsid has no route`() {
        assertNull(session().route("blue.catbird.mlsChat.getConvos", "GET"))
    }

    @Test
    fun `a cutover refusal closes the gate through response observation`() {
        val gate = CleanChatGate().apply { markCapable(CanonicalUuid.generate()) }
        val response = ChatGatewayResponse(
            status = 400,
            headers = emptyMap(),
            body = """{"error":"CutoverRequired","message":"not cut over"}""",
        )
        session(gate = gate).observe(response)
        assertEquals(
            CleanChatCapability.Blocked(BlockReason.SERVER_NOT_CUT_OVER),
            gate.capability(),
        )
    }

    @Test
    fun `a success body is never read as an error`() {
        val gate = CleanChatGate().apply { markCapable(CanonicalUuid.generate()) }
        val response = ChatGatewayResponse(200, emptyMap(), """{"error":"CutoverRequired"}""")
        session(gate = gate).observe(response)
        assertTrue("a 200 must not close the gate", gate.isSendAllowed())
    }
    @Test
    fun `persistent device binding is the production capability source`() {
        val gate = CleanChatGate()
        val session = ChatDeviceSession(
            identityStore = FakeStore(),
            gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
            gate = gate,
            serverEnrollmentEvidence = { DeviceAuthBindingStatus(DEVICE_ID, 1, "2026-08-16T00:00:00Z") },
        )

        assertTrue(session.isSendAllowed(did))
        assertTrue(gate.isCapable())
        assertEquals(CleanChatCapability.Capable(DEVICE_ID), gate.capability())
    }

    @Test
    fun `a locally minted uuid without server enrollment evidence stays fail closed`() {
        val gate = CleanChatGate()
        val session = ChatDeviceSession(
            identityStore = FakeStore(),
            gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
            gate = gate,
            serverEnrollmentEvidence = { null },
        )

        assertFalse(session.isSendAllowed(did))
        assertEquals(
            CleanChatCapability.Blocked(BlockReason.DEVICE_NOT_ENROLLED),
            gate.capability(),
        )
    }

    @Test
    fun `enrollment evidence for a different device cannot open the gate`() {
        val gate = CleanChatGate()
        val session = ChatDeviceSession(
            identityStore = FakeStore(),
            gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
            gate = gate,
            serverEnrollmentEvidence = { DeviceAuthBindingStatus(DEVICE_ID, 1, "2026-08-16T00:00:00Z") },
        )
        assertTrue(session.isSendAllowed(did))

        // The gate is bound to the enrolled device; a different device id
        // cannot re-open it.
        val other = ChatDeviceSession(
            identityStore = FakeStore(),
            gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
            gate = gate,
            serverEnrollmentEvidence = { DeviceAuthBindingStatus("11111111-1111-4111-8111-111111111111", 1, "2026-08-16T00:00:00Z") },
        )
        assertFalse(other.isSendAllowed(did))
    }

}
