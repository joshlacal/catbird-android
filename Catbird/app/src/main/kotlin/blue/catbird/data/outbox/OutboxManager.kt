package blue.catbird.data.outbox

import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.domain.model.DraftPost
import kotlinx.coroutines.flow.Flow

/**
 * Result metrics returned after a queue drain cycle.
 */
data class OutboxDrainResult(
    val totalProcessed: Int = 0,
    val succeeded: Int = 0,
    val failedRetryable: Int = 0,
    val failedTerminal: Int = 0,
)

/**
 * Interface managing the offline outbox: optimistic queueing, transactional persistence,
 * rate-limited FIFO drainage, exponential backoff, and idempotency safeguards.
 */
interface OutboxManager {
    /**
     * Optimistically enqueues a post creation or reply.
     * Returns the generated action ID.
     */
    suspend fun enqueuePost(
        draft: DraftPost,
        ownerDid: String? = null,
    ): String

    /**
     * Optimistically enqueues a like action.
     * Returns the generated action ID.
     */
    suspend fun enqueueLike(
        postUri: String,
        postCid: String,
        ownerDid: String? = null,
    ): String

    /**
     * Optimistically enqueues an unlike action.
     * Returns the generated action ID.
     */
    suspend fun enqueueUnlike(
        likeUri: String,
        ownerDid: String? = null,
        postUri: String = "",
    ): String

    /**
     * Optimistically enqueues a repost action.
     * Returns the generated action ID.
     */
    suspend fun enqueueRepost(
        postUri: String,
        postCid: String,
        ownerDid: String? = null,
    ): String

    /**
     * Optimistically enqueues an unrepost action.
     * Returns the generated action ID.
     */
    suspend fun enqueueUnrepost(
        repostUri: String,
        ownerDid: String? = null,
        postUri: String = "",
    ): String

    /**
     * Optimistically enqueues an MLS chat message.
     * Returns the generated action ID.
     */
    suspend fun enqueueMessage(
        conversationId: String,
        text: String,
        replyToId: String? = null,
        ownerDid: String? = null,
    ): String

    /**
     * Optimistically enqueues a Bluesky direct chat message.
     * Returns the generated action ID.
     */
    suspend fun enqueueBskyMessage(
        conversationId: String,
        text: String,
        replyToId: String? = null,
        ownerDid: String? = null,
    ): String

    /**
     * Processes and replays queued actions in FIFO order with rate limiting
     * and exponential backoff retry.
     */
    suspend fun drainQueue(ownerDid: String? = null): OutboxDrainResult

    /**
     * Observes the count of pending and in-flight actions for the given user.
     */
    fun observePendingCount(ownerDid: String? = null): Flow<Int>

    /**
     * Observes the list of all outbox actions for the given user.
     */
    fun observeOutbox(ownerDid: String? = null): Flow<List<OutboxEntity>>

    /**
     * Retrieves a single outbox action by ID, or null if not found.
     */
    suspend fun getActionById(id: String): OutboxEntity? = null

    /**
     * Removes an action from the outbox.
     */
    suspend fun removeAction(id: String)

    /**
     * Manually triggers an immediate retry for a failed action.
     */
    suspend fun retryAction(id: String)

    /**
     * Clears all completed actions for the given user.
     */
    suspend fun clearCompleted(ownerDid: String? = null)
}
