package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsDirectRequestInventoryScope
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsProtocolVersion
import kotlinx.serialization.json.Json

internal fun canonicalRequestInventoryScope(scope: BlueCatbirdChatDefsDirectRequestInventoryScope?): String {
    require(scope != null && scope.scopeDigest.data.size == 32 && scope.supportedProtocolVersions == listOf(
        BlueCatbirdChatDefsDefsProtocolVersion.value_1, BlueCatbirdChatDefsDefsProtocolVersion.value_2)) {
        "Encrypted request inventory scope is missing or incompatible"
    }
    return Json.encodeToString(BlueCatbirdChatDefsDirectRequestInventoryScope.serializer(), scope)
}

/** Scoped pagination is transport state, never consent or removal authority. */
internal class RequestInventoryTracker {
    private data class Fence(val session: String, val snapshot: String, val scope: String)
    private val cursors = linkedMapOf<Triple<String, String, String>, Fence>()

    @Synchronized
    fun observe(owner: String, device: String, cursor: String?, session: String,
        snapshot: String, scope: String, hasMore: Boolean, next: String?) {
        require(hasMore == (next != null) && (next == null || next != cursor)) { "Inventory continuation is inconsistent" }
        val fence = Fence(session, snapshot, scope)
        if (cursor != null) {
            require(cursors[Triple(owner, device, cursor)] == fence) { "Inventory scope or account changed" }
        }
        if (next != null) {
            val key = Triple(owner, device, next)
            require(cursors[key]?.let { it == fence } != false) { "Inventory cursor was reused under a different scope" }
            cursors[key] = fence
            // Eviction fails any displaced continuation closed; a new first page
            // remains available. Never retain an unbounded cursor cache.
            while (cursors.size > 128) cursors.remove(cursors.keys.first())
        }
    }
}
