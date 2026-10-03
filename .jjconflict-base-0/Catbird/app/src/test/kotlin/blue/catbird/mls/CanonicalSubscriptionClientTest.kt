package blue.catbird.mls

import blue.catbird.mls.chatv2.CanonicalChatClient
import blue.catbird.mls.chatv2.CanonicalChatRequestException
import blue.catbird.mls.chatv2.ChatDeviceIdentityStore
import blue.catbird.mls.chatv2.ChatDeviceSession
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayRequest
import blue.catbird.mls.chatv2.ChatGatewayResponse
import blue.catbird.mls.chatv2.ChatWireContract
import blue.catbird.mls.chatv2.CleanChatGate
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatSubscribeEventsMessage
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 5 Step 2 tests: the canonical subscription seam must be the ONLY path
 * to the socket (never a proxied upgrade, never a synthesized ticket), the
 * ticket must bind the inventory-session snapshot cursor, and the
 * delivery-service binary frames must decode into canonical messages.
 * Binary frame rejection and interop fixtures are covered in the wire tests.
 */
class CanonicalSubscriptionClientTest {

    private val did = "did:plc:abcdefghijklmnopqrstuvwx"
    private val deviceId = "e9a27f41-d4a6-4507-8687-b921733ec41a"

    private val ticket = SubscriptionTicket(
        ticket = "ticket",
        endpoint = "wss://ds.example/xrpc/blue.catbird.chat.subscribeEvents",
        expiresAt = "2026-08-16T12:00:00.000Z",
        cursor = "snapshot-cursor",
    )

    private class FakeStore : ChatDeviceIdentityStore {
        override fun deviceIdFor(did: String): String? = DEVICE_ID
        override fun saveDeviceId(did: String, deviceId: String) = Unit
    }

    private class FakeGateway(
        private val responses: MutableList<ChatGatewayResponse>,
    ) : ChatGatewayClient {
        val calls = mutableListOf<ChatGatewayRequest>()

        override suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse {
            calls += request
            return responses.removeAt(0)
        }
    }

    private fun canonical(gateway: FakeGateway): CanonicalChatClient =
        CanonicalChatClient(ChatDeviceSession(FakeStore(), gateway, CleanChatGate().apply { markCapable(DEVICE_ID) }))

    private fun client(
        canonical: CanonicalChatClient,
        did: String? = this.did,
        socketFactory: SubscriptionSocketFactory = SubscriptionSocketFactory { url ->
            flowOf(BlueCatbirdChatDefsSubscriptionMessage.Unexpected(
                kotlinx.serialization.json.Json.parseToJsonElement("{}"),
            ))
        },
    ) = CanonicalSubscriptionClient(canonical, didProvider = { did }, socketFactory = socketFactory)

    private fun conversationsPage() = ChatGatewayResponse(
        200,
        emptyMap(),
        """{"items":[],"inventorySessionId":"session-1","snapshotEventCursor":"snapshot-cursor",
            "nextPageCursor":null,"hasMore":false,"snapshotExpiresAt":"2026-08-16T12:00:00.000Z"}""",
    )

    private fun welcomesPage() = ChatGatewayResponse(
        200,
        emptyMap(),
        """{"items":[],"inventorySessionId":"session-1","snapshotEventCursor":"snapshot-cursor",
            "nextPageCursor":null,"hasMore":false,"snapshotExpiresAt":"2026-08-16T12:00:00.000Z"}""",
    )

    private fun recoveryPage() = ChatGatewayResponse(
        200,
        emptyMap(),
        """{"items":[],"inventorySessionId":"session-1","snapshotEventCursor":"snapshot-cursor",
            "nextPageCursor":null,"hasMore":false,"snapshotExpiresAt":"2026-08-16T12:00:00.000Z"}""",
    )

    private fun ticketResponse() = ChatGatewayResponse(
        200,
        emptyMap(),
        """{"ticket":"ticket","endpoint":"wss://ds.example/xrpc/blue.catbird.chat.subscribeEvents",
            "expiresAt":"2026-08-16T12:00:00.000Z"}""",
    )

    @Test
    fun `a missing authenticated did fails closed before any ticket call`() = runTest {
        val gateway = FakeGateway(mutableListOf())
        val error = runCatching { client(canonical(gateway), did = null).fetchTicket() }.exceptionOrNull()
        assertTrue(error is CanonicalChatRequestException)
        assertTrue(error!!.message!!.contains("DID"))
        assertEquals(0, gateway.calls.size)
    }

    @Test
    fun `ticket fetch acquires the inventory session through the canonical seam`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse()),
        )
        val stream = client(canonical(gateway))

        val ticket = stream.fetchTicket()

        assertEquals("ticket", ticket.ticket)
        assertEquals("wss://ds.example/xrpc/blue.catbird.chat.subscribeEvents", ticket.endpoint)
        assertEquals("snapshot-cursor", ticket.cursor)
        // 3 inventory reads + 1 ticket mint, all through the canonical NSIDs.
        assertEquals(4, gateway.calls.size)
        assertEquals("blue.catbird.chat.getConversations", gateway.calls[0].nsid)
        assertEquals("blue.catbird.chat.getPendingWelcomes", gateway.calls[1].nsid)
        assertEquals("blue.catbird.chat.getLeafRecoveryInbox", gateway.calls[2].nsid)
        assertEquals("blue.catbird.chat.getSubscriptionTicket", gateway.calls[3].nsid)
        assertEquals("POST", gateway.calls[3].method)
        // The mint body carries the session id and the exact snapshot cursor.
        val body = String(gateway.calls[3].body!!, Charsets.UTF_8)
        assertTrue(body.contains("session-1"))
        assertTrue(body.contains("snapshot-cursor"))
    }

    @Test
    fun `ticket fetch reuses the retained inventory session on reconnect`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(), ticketResponse()),
        )
        val stream = client(canonical(gateway))

        stream.fetchTicket()
        stream.fetchTicket()

        // Second mint reuses the session: no new inventory reads.
        assertEquals(5, gateway.calls.size)
        assertEquals("blue.catbird.chat.getSubscriptionTicket", gateway.calls[4].nsid)
    }
    @Test
    fun `reconnect mints and opens with the latest event cursor`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
                conversationsPageWithCursor("cursor-2"), welcomesPageWithCursor("cursor-2"),
                recoveryPageWithCursor("cursor-2"), ticketResponseWithCursor("cursor-2"),
            ),
        )
        val captured = mutableListOf<String>()
        val stream = client(
            canonical(gateway),
            socketFactory = SubscriptionSocketFactory { url ->
                captured += url
                flowOf(BlueCatbirdChatDefsSubscriptionMessage.Unexpected(
                    kotlinx.serialization.json.Json.parseToJsonElement("{}"),
                ))
            },
        )

        stream.fetchTicket()
        val reconnectTicket = stream.fetchTicket("cursor-2")
        stream.subscribe(reconnectTicket).first()

        assertEquals("cursor-2", reconnectTicket.cursor)
        assertTrue(String(gateway.calls.last { it.nsid.endsWith("getSubscriptionTicket") }.body!!).contains("cursor-2"))
        assertTrue(captured.single().contains("cursor=cursor-2"))
    }

    @Test
    fun `fresh inventory snapshot replaces a stale reconnect cursor`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(
                conversationsPageWithCursor("cursor-3"),
                welcomesPageWithCursor("cursor-3"),
                recoveryPageWithCursor("cursor-3"),
                ticketResponseWithCursor("cursor-3"),
            ),
        )
        val stream = client(canonical(gateway))

        val refreshed = stream.fetchTicket("cursor-2")

        assertEquals("cursor-3", refreshed.cursor)
        assertTrue(String(gateway.calls.last().body!!).contains("cursor-3"))
    }

    @Test
    fun `inventory session expired re-fetches a fresh inventory session`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
                ChatGatewayResponse(400, emptyMap(), """{"error":"InventorySessionExpired"}"""),
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
            ),
        )
        val stream = client(canonical(gateway))

        stream.fetchTicket()
        val retried = stream.fetchTicket()

        assertEquals("ticket", retried.ticket)
        assertEquals(9, gateway.calls.size)
    }


    @Test
    fun `stale ticket re-fetches a fresh inventory session`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
                ChatGatewayResponse(400, emptyMap(), """{"error":"InvalidTicket"}"""),
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
            ),
        )
        val stream = client(canonical(gateway))

        stream.fetchTicket()
        val retried = stream.fetchTicket()

        assertEquals("ticket", retried.ticket)
        assertEquals(9, gateway.calls.size)
        assertEquals(
            listOf(
                "blue.catbird.chat.getConversations",
                "blue.catbird.chat.getPendingWelcomes",
                "blue.catbird.chat.getLeafRecoveryInbox",
                "blue.catbird.chat.getSubscriptionTicket",
                "blue.catbird.chat.getSubscriptionTicket",
                "blue.catbird.chat.getConversations",
                "blue.catbird.chat.getPendingWelcomes",
                "blue.catbird.chat.getLeafRecoveryInbox",
                "blue.catbird.chat.getSubscriptionTicket",
            ),
            gateway.calls.map { it.nsid },
        )
    }

    @Test
    fun `inventory session mismatch re-fetches a fresh inventory session`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
                ChatGatewayResponse(400, emptyMap(), """{"error":"InventorySessionMismatch"}"""),
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
            ),
        )
        val stream = client(canonical(gateway))

        stream.fetchTicket()
        val retried = stream.fetchTicket()

        assertEquals("ticket", retried.ticket)
        assertEquals(9, gateway.calls.size)
        assertEquals(
            listOf(
                "blue.catbird.chat.getConversations",
                "blue.catbird.chat.getPendingWelcomes",
                "blue.catbird.chat.getLeafRecoveryInbox",
                "blue.catbird.chat.getSubscriptionTicket",
                "blue.catbird.chat.getSubscriptionTicket",
                "blue.catbird.chat.getConversations",
                "blue.catbird.chat.getPendingWelcomes",
                "blue.catbird.chat.getLeafRecoveryInbox",
                "blue.catbird.chat.getSubscriptionTicket",
            ),
            gateway.calls.map { it.nsid },
        )
    }

    @Test
    fun `inventory incomplete re-fetches a fresh inventory session`() = runTest {
        val gateway = FakeGateway(
            mutableListOf(
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
                ChatGatewayResponse(400, emptyMap(), """{"error":"InventoryIncomplete"}"""),
                conversationsPage(), welcomesPage(), recoveryPage(), ticketResponse(),
            ),
        )
        val stream = client(canonical(gateway))

        stream.fetchTicket()
        val retried = stream.fetchTicket()

        assertEquals("ticket", retried.ticket)
        assertEquals(9, gateway.calls.size)
    }

    @Test
    fun `cursor mismatch and session missing are classified as stale ticket errors`() {
        val stream = client(canonical(FakeGateway(mutableListOf())))

        listOf(
            "InventorySessionMismatch",
            "InventoryIncomplete",
            "CursorMismatch",
            "SessionMissing",
            "SessionBindingMismatch",
            "InvalidTicket",
            "TicketExpired",
            "CursorExpired",
            "InventorySessionExpired",
        ).forEach { errorName ->
            val ex = blue.catbird.mls.chatv2.ChatGatewayException(
                blue.catbird.mls.chatv2.ChatProtocolError.Other(errorName, "test"),
            )
            assertTrue("Expected $errorName to be classified as stale", stream.isStaleTicketError(ex))
        }
    }


    @Test
    fun `subscribe opens the direct delivery-service socket with ticket and cursor`() = runTest {
        val captured = mutableListOf<String>()
        val factory = SubscriptionSocketFactory { url ->
            captured += url
            flowOf(BlueCatbirdChatDefsSubscriptionMessage.Unexpected(
                kotlinx.serialization.json.Json.parseToJsonElement("{}"),
            ))
        }
        val stream = client(mockk(relaxed = true), socketFactory = factory)

        stream.subscribe(ticket).first()

        assertEquals(1, captured.size)
        val url = captured.single()
        assertTrue("direct delivery-service URL, not a proxied nest URL", url.startsWith("wss://ds.example/xrpc/blue.catbird.chat.subscribeEvents?"))
        assertTrue(url.contains("ticket=ticket"))
        assertTrue(url.contains("cursor=snapshot-cursor"))
    }

    private fun conversationsPageWithCursor(cursor: String) = ChatGatewayResponse(
        200,
        emptyMap(),
        """{"items":[],"inventorySessionId":"session-2","snapshotEventCursor":"$cursor",
            "nextPageCursor":null,"hasMore":false,"snapshotExpiresAt":"2026-08-16T12:00:00.000Z"}""",
    )

    private fun welcomesPageWithCursor(cursor: String) = conversationsPageWithCursor(cursor)

    private fun recoveryPageWithCursor(cursor: String) = conversationsPageWithCursor(cursor)

    private fun ticketResponseWithCursor(cursor: String) = ticketResponse()

    private companion object {
        const val DEVICE_ID = "e9a27f41-d4a6-4507-8687-b921733ec41a"
    }
}
