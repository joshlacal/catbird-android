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
        val observed = mutableMapOf<String, String>()
        override fun deviceIdFor(did: String): String? = stored[did]
        override fun saveDeviceId(did: String, deviceId: String) {
            stored[did] = deviceId
        }
        override fun observedJktFor(did: String): String? = observed[did]
        override fun saveObservedJkt(did: String, jkt: String) {
            observed[did] = jkt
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
    fun `every request carries the device id header`() {
        val session = session()
        val headers = session.requestHeaders(did)
        assertEquals(setOf(ChatWireContract.DEVICE_ID_HEADER), headers.keys)
        assertTrue(CanonicalUuid.isValid(headers.getValue(ChatWireContract.DEVICE_ID_HEADER)))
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

        session.observe(ChatGatewayResponse(200, mapOf(ChatWireContract.DPOP_JKT_HEADER to "jkt-b"), "{}"), requestB)
        session.observe(ChatGatewayResponse(200, mapOf(ChatWireContract.DPOP_JKT_HEADER to "jkt-a"), "{}"), requestA)

        assertEquals("jkt-a", store.observed["did:plc:alice"])
        assertEquals("jkt-b", store.observed["did:plc:bob"])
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
                ChatGatewayResponse(200, mapOf(ChatWireContract.DPOP_JKT_HEADER to "stale"), "{}"),
                request,
            )
        }.exceptionOrNull()
        assertTrue(thrown is CanonicalChatBindingUnavailableException)
    }

    @Test
    fun `a GET against the two bootstrap endpoints is a preflight, not a call`() {
        val session = session()
        assertEquals(
            ChatRoute.DeviceKeyPreflight(ChatRoute.KeySlot.ACTIVE),
            session.route("blue.catbird.chat.enrollDevice", "GET"),
        )
        assertEquals(
            ChatRoute.DeviceKeyPreflight(ChatRoute.KeySlot.ROTATION),
            session.route("blue.catbird.chat.rebindDeviceAuthentication", "GET"),
        )
        // Their real POST profile is unaffected.
        assertTrue(session.route("blue.catbird.chat.enrollDevice", "POST") is ChatRoute.Proxied)
    }

    @Test
    fun `a GET against an ordinary POST endpoint is not a preflight`() {
        val route = session().route("blue.catbird.chat.sendMessage", "GET")
        assertTrue("only the two bootstrap endpoints preflight", route is ChatRoute.Proxied)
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
    fun `preflight returns the thumbprint the signed body must name`() = runBlocking {
        val gateway = FakeGateway(
            ChatGatewayResponse(
                status = 200,
                headers = mapOf(ChatWireContract.DPOP_JKT_HEADER to "thumb-abc"),
                body = """{"actorDid":"$did","deviceId":"d","dpopJkt":"thumb-abc"}""",
            )
        )
        val session = session(gateway = gateway)
        val result = session.preflight(did, ChatRoute.KeySlot.ACTIVE)

        assertEquals("thumb-abc", result.jkt)
        assertEquals(did, result.actorDid)
        assertEquals("blue.catbird.chat.enrollDevice", gateway.calls.single().nsid)
        assertEquals("GET", gateway.calls.single().method)
        assertEquals("thumb-abc", session.lastObservedJkt(did))
    }

    @Test
    fun `a rotation preflight throws because rebind was retired in ADR-001`() {
        val thrown = runCatching {
            runBlocking { session().preflight(did, ChatRoute.KeySlot.ROTATION) }
        }.exceptionOrNull()
        assertTrue(thrown is UnsupportedOperationException)
    }

    @Test
    fun `a preflight missing its thumbprint fails rather than returning a blank`() {
        val gateway = FakeGateway(
            ChatGatewayResponse(200, emptyMap(), """{"actorDid":"$did","deviceId":"d"}""")
        )
        val thrown = runCatching {
            runBlocking { session(gateway = gateway).preflight(did, ChatRoute.KeySlot.ACTIVE) }
        }.exceptionOrNull()
        assertTrue(thrown is ChatGatewayException)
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

        // Under ADR-001, enrollment evidence alone authorizes sending without DPoP JKT echo.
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
        // Authorize gate with the enrolled device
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

    @Test
    fun `isSendAllowed with null evidence preserves terminal blocks and fails closed`() {
        val terminalReasons = listOf(
            BlockReason.DEVICE_REVOKED,
            BlockReason.SERVER_NOT_CUT_OVER,
            BlockReason.INVALID_IDENTITY,
        )
        for (terminal in terminalReasons) {
            val gate = CleanChatGate()
            gate.block(terminal)

            val session = ChatDeviceSession(
                identityStore = FakeStore(),
                gateway = FakeGateway(ChatGatewayResponse(200, emptyMap(), "{}")),
                gate = gate,
                serverEnrollmentEvidence = { null },
            )

            assertFalse(session.isSendAllowed(did))
            assertEquals("Terminal block must remain intact", CleanChatCapability.Blocked(terminal), gate.capability())
            assertFalse("Subsequent authorizeDevice must fail closed", gate.authorizeDevice(DEVICE_ID))
        }
    }
}
