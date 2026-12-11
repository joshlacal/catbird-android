package blue.catbird.domain.model

import java.time.Instant

/**
 * Domain representation of an actor's live status.
 *
 * Maps from [app.bsky.actor.defs#statusView] when status is "app.bsky.actor.status#live".
 * Profile badges use the indexed view. Editing reads the underlying account record and its CID.
 */
data class LiveStatus(
    val uri: String?,
    val cid: String?,
    val expiresAt: Instant?,
    val isDisabled: Boolean,
    val external: LiveExternal?,
)

data class LiveExternal(
    val uri: String,
    val title: String,
    val description: String,
    val thumbUrl: String?,
)

/**
 * Fully-resolved, viewer-facing verdict after checking validity gates.
 */
data class ResolvedLiveStatus(
    val isActive: Boolean,
    val status: LiveStatus?,
) {
    companion object {
        val NOT_LIVE = ResolvedLiveStatus(isActive = false, status = null)
    }
}
