package blue.catbird.mls

import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.*
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant

class CanonicalWelcomeLookupTest {
    private val owner = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
    private val device = "22222222-2222-4222-9222-222222222222"
    private val cid = "11111111-1111-4111-9111-111111111111"
    private val now = Instant.parse("2026-09-19T00:00:00Z")
    private val expires = ATProtocolDate("2026-09-20T00:00:00.000Z")
    private val scope = BlueCatbirdChatDefsDirectRequestInventoryScope(
        listOf(BlueCatbirdChatDefsDefsProtocolVersion.value_1, BlueCatbirdChatDefsDefsProtocolVersion.value_2),
        Bytes(ByteArray(32)))
    private val bytes = byteArrayOf(1, 2, 3)

    private fun conversationPage() = BlueCatbirdChatGetConversationsOutput(
        items = emptyList(), inventorySessionId = "retained-inventory-session", snapshotEventCursor = "event-fence",
        hasMore = false, snapshotExpiresAt = expires, inventoryScope = scope)
    private fun welcomePage(items: List<BlueCatbirdChatGetPendingWelcomesOutputItemsUnion>, next: String? = null) =
        BlueCatbirdChatGetPendingWelcomesOutput(items, "retained-inventory-session", "event-fence",
            next, next != null, expires, scope)
    private fun ordinary(deviceId: String = device, conversationId: String = cid): BlueCatbirdChatGetPendingWelcomesOutputItemsUnion {
        val coordinates = mockk<BlueCatbirdChatDefsConversationCoordinates> {
            every { this@mockk.conversationId } returns conversationId
        }
        return BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView(
            mockk<BlueCatbirdChatDefsWelcomeView> {
                every { this@mockk.conversationId } returns conversationId
                every { recipientDid } returns DID.parse(owner)
                every { recipientDeviceId } returns deviceId
                every { this@mockk.coordinates } returns coordinates
                every { status } returns BlueCatbirdChatDefsDefsWelcomeStatus.value_pending
                every { opaqueWelcome } returns Bytes(bytes)
                every { sha256 } returns Bytes(MessageDigest.getInstance("SHA-256").digest(bytes))
                every { expiresAt } returns expires
            })
    }

    @Test fun `lookup uses retained session and scans beyond unrelated and request items`() = runTest {
        val calls = mutableListOf<Pair<String, String?>>()
        val pages = ArrayDeque(listOf(
            welcomePage(listOf(ordinary(conversationId = "44444444-4444-4444-9444-444444444444"),
                BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView(mockk())), "next-page"),
            welcomePage(listOf(ordinary()))))
        val result = lookupOrdinaryWelcome(cid, owner, device, {}, { conversationPage() }, { session, cursor ->
            calls += session to cursor
            pages.removeFirst()
        }, now)
        assertArrayEquals(bytes, result)
        assertEquals(listOf("retained-inventory-session" to null, "retained-inventory-session" to "next-page"), calls)
    }

    @Test fun `substituted scope never returns a previously found Welcome`() = runTest {
        val pages = ArrayDeque(listOf(welcomePage(listOf(ordinary()), "next"),
            welcomePage(emptyList()).copy(snapshotEventCursor = "foreign-snapshot")))
        val error = runCatching { lookupOrdinaryWelcome(cid, owner, device, {}, { conversationPage() },
            { _, _ -> pages.removeFirst() }, now) }.exceptionOrNull()
        assertTrue(error is OrchestratorBridgeException.InvalidInput)
    }

    @Test fun `wrong device and direct request only pages cannot enter ordinary import`() = runTest {
        val wrongDevice = runCatching { lookupOrdinaryWelcome(cid, owner, device, {}, { conversationPage() },
            { _, _ -> welcomePage(listOf(ordinary(deviceId = "33333333-3333-4333-9333-333333333333"))) }, now) }.exceptionOrNull()
        assertTrue(wrongDevice is OrchestratorBridgeException.InvalidInput)
        val requestOnly = runCatching { lookupOrdinaryWelcome(cid, owner, device, {}, { conversationPage() },
            { _, _ -> welcomePage(listOf(BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView(mockk()))) }, now) }.exceptionOrNull()
        assertTrue(requestOnly is OrchestratorBridgeException.ServerException)
        assertEquals(404, (requestOnly as OrchestratorBridgeException.ServerException).status.toInt())
    }
}
