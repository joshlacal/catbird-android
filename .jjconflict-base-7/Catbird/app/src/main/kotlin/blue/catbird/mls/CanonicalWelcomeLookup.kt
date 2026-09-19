package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsWelcomeStatus
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationsOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutputItemsUnion
import java.security.MessageDigest
import java.time.Instant

/** Resolves ordinary MLS Welcomes through one bounded, representation-scoped inventory.
 * Encrypted direct request bundles remain the shared request engine's responsibility.
 */
internal suspend fun lookupOrdinaryWelcome(
    conversationID: String,
    owner: String,
    device: String,
    requireCurrentOwner: () -> Unit,
    conversations: suspend (String?) -> BlueCatbirdChatGetConversationsOutput,
    welcomes: suspend (String, String?) -> BlueCatbirdChatGetPendingWelcomesOutput,
    now: Instant = Instant.now(),
): ByteArray {
    data class Fence(val session: String, val eventCursor: String, val scope: String, val expires: String)
    fun invalid(reason: String): Nothing = throw OrchestratorBridgeException.InvalidInput(reason)
    fun nextCursor(hasMore: Boolean, next: String?, seen: MutableSet<String>): String? {
        if (hasMore != (next != null) || (next != null && (!seen.add(next) || seen.size > 100))) {
            invalid("Welcome inventory has an inconsistent or repeated continuation")
        }
        return next
    }
    var fence: Fence? = null
    var cursor: String? = null
    val seen = mutableSetOf<String>()
    do {
        requireCurrentOwner()
        val page = conversations(cursor)
        requireCurrentOwner()
        val current = Fence(page.inventorySessionId, page.snapshotEventCursor,
            canonicalRequestInventoryScope(page.inventoryScope), page.snapshotExpiresAt.toString())
        if (fence != null && current != fence) invalid("Conversation inventory scope changed during Welcome lookup")
        if (runCatching { Instant.parse(current.expires).isAfter(now) }.getOrDefault(false).not()) {
            invalid("Welcome inventory session expired")
        }
        fence = current
        cursor = nextCursor(page.hasMore, page.nextPageCursor, seen)
    } while (cursor != null)
    val retained = requireNotNull(fence)
    seen.clear()
    var result: ByteArray? = null
    do {
        requireCurrentOwner()
        val page = welcomes(retained.session, cursor)
        requireCurrentOwner()
        val current = Fence(page.inventorySessionId, page.snapshotEventCursor,
            canonicalRequestInventoryScope(page.inventoryScope), page.snapshotExpiresAt.toString())
        if (current != retained) invalid("Welcome page does not match its inventory session")
        for (item in page.items) {
            when (item) {
                is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.DirectRequestWelcomeView -> Unit
                is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.Unexpected -> invalid("Unsupported Welcome inventory kind")
                is BlueCatbirdChatGetPendingWelcomesOutputItemsUnion.WelcomeView -> {
                    val value = item.value
                    if (value.conversationId != conversationID) continue
                    if (value.recipientDid.toString() != owner || value.recipientDeviceId != device ||
                        value.coordinates.conversationId != conversationID) invalid("Welcome recipient or conversation binding mismatch")
                    if (value.status != BlueCatbirdChatDefsDefsWelcomeStatus.value_pending) continue
                    val bytes = value.opaqueWelcome.data
                    if (bytes.isEmpty() || !MessageDigest.getInstance("SHA-256").digest(bytes).contentEquals(value.sha256.data) ||
                        !runCatching { Instant.parse(value.expiresAt.toString()).isAfter(now) }.getOrDefault(false)) {
                        invalid("Welcome artifact is malformed or expired")
                    }
                    if (result != null) invalid("Ambiguous pending Welcomes for this conversation")
                    result = bytes
                }
            }
        }
        cursor = nextCursor(page.hasMore, page.nextPageCursor, seen)
    } while (cursor != null)
    requireCurrentOwner()
    return result ?: throw OrchestratorBridgeException.ServerException(404u, "No ordinary Welcome is available for this conversation")
}
