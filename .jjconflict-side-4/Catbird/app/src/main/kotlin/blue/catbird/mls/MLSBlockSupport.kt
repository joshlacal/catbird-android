package blue.catbird.mls

/**
 * Minimal view of an MLS conversation used by block-aware features:
 * just the id and the member DID list, so the coordinator can decide
 * which conversations to leave when a user is blocked.
 */
data class ConvoSnapshot(
    val id: String,
    val memberDids: List<String>,
)

/**
 * Read/leave interface used by block-aware features.
 * Implemented by an adapter over [MLSClient] / [CatbirdClientBridge].
 *
 * Kept narrow so the coordinator is trivially testable without Android
 * or UniFFI dependencies.
 */
interface MLSGroupEnumerator {
    /** Enumerate every MLS conversation the current user is a member of. */
    suspend fun listConversationSnapshots(): List<ConvoSnapshot>

    /** Leave a single conversation by id. May throw on network/MLS errors. */
    suspend fun leaveConversation(convoId: String)
}

/**
 * Graph/block interface used by block-aware features.
 * Implemented by an adapter over [blue.catbird.data.repository.ProfileRepository]
 * (for block/unblock) and [blue.catbird.data.repository.ModerationRepository]
 * (for listOwnBlocks pagination).
 */
interface MLSGraphBlockPublisher {
    /** Publish an app.bsky.graph.block record for [did]. */
    suspend fun blockUser(did: String)

    /** Delete the block record for [did] (no-op if not blocked). */
    suspend fun unblockUser(did: String)

    /**
     * All DIDs the current user has blocked (paginated fetch of
     * app.bsky.graph.getBlocks). Used by one-shot reconciliation.
     */
    suspend fun listOwnBlocks(): Set<String>
}
