package blue.catbird.mls

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges ATProto blocks and MLS group membership.
 *
 * When the current user blocks another user, we want to:
 *   1. Publish the app.bsky.graph.block record (so everywhere honours it).
 *   2. Leave every MLS conversation that still has the blocked user as a
 *      member — 1:1 DMs and shared groups alike.
 *
 * Unblocking is deliberately asymmetric: it removes the block record but
 * does not try to rejoin anything. Re-joining would require an external
 * commit (epoch advancement) and, socially, a block-then-unblock should
 * not silently re-expose the user to a group conversation they left.
 *
 * [reconcile] is a one-shot catch-up called at app launch / [MLSClient]
 * context creation so that blocks made from another device also take
 * effect on this device's MLS membership.
 */
@Singleton
class MLSBlockCoordinator @Inject constructor(
    private val mls: MLSGroupEnumerator,
    private val graph: MLSGraphBlockPublisher,
) {

    /** Conversations where [did] is currently a member. */
    suspend fun affectedConversations(did: String): List<ConvoSnapshot> =
        mls.listConversationSnapshots().filter { did in it.memberDids }

    /**
     * Publish the block record, then leave every affected conversation.
     * Leave failures are logged and swallowed — publishing the block is
     * the user-visible action and must succeed; MLS cleanup is best-effort
     * (and will be retried by [reconcile] on next launch if needed).
     */
    suspend fun block(did: String) {
        val affected = affectedConversations(did)
        graph.blockUser(did)
        for (convo in affected) {
            runCatching { mls.leaveConversation(convo.id) }
                .onFailure { Timber.e(it, "$TAG: leave ${convo.id} failed after blocking $did") }
        }
        if (affected.isNotEmpty()) {
            Timber.i("$TAG: blocked $did, left ${affected.size} shared conversation(s)")
        }
    }

    /** Unblock [did]. Does NOT rejoin any previously-left MLS groups. */
    suspend fun unblock(did: String) {
        graph.unblockUser(did)
    }

    /**
     * One-shot reconciliation. Pulls the set of DIDs the user has blocked
     * and leaves any MLS conversation still containing one. Returns the
     * conversation ids actually left (empty list if nothing to do).
     *
     * Safe to call more than once; idempotent modulo network calls.
     */
    suspend fun reconcile(): List<String> {
        val blocked = graph.listOwnBlocks()
        if (blocked.isEmpty()) return emptyList()
        val convos = mls.listConversationSnapshots()
        val toLeave = convos.filter { it.memberDids.any(blocked::contains) }
        val left = mutableListOf<String>()
        for (convo in toLeave) {
            runCatching {
                mls.leaveConversation(convo.id)
                left += convo.id
            }.onFailure { Timber.w(it, "$TAG: reconcile leave ${convo.id} failed") }
        }
        if (left.isNotEmpty()) {
            Timber.i("$TAG: reconcile — left ${left.size} group(s) due to ${blocked.size} block(s)")
        }
        return left
    }

    companion object {
        private const val TAG = "MLSBlockCoord"
    }
}
