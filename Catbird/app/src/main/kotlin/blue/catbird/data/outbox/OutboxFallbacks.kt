package blue.catbird.data.outbox

import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.domain.model.DraftPost
import blue.catbird.network.NetworkMonitor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal object AlwaysOnlineNetworkMonitor : NetworkMonitor {
    override val isOnline: Flow<Boolean> = flowOf(true)

    override fun isCurrentlyOnline(): Boolean = true
}

internal object NoOpOutboxManager : OutboxManager {
    override suspend fun enqueuePost(
        draft: DraftPost,
        ownerDid: String?,
    ): String = ""

    override suspend fun enqueueLike(
        postUri: String,
        postCid: String,
        ownerDid: String?,
    ): String = ""

    override suspend fun enqueueUnlike(
        likeUri: String,
        ownerDid: String?,
        postUri: String,
    ): String = ""

    override suspend fun enqueueRepost(
        postUri: String,
        postCid: String,
        ownerDid: String?,
    ): String = ""

    override suspend fun enqueueUnrepost(
        repostUri: String,
        ownerDid: String?,
        postUri: String,
    ): String = ""

    override suspend fun enqueueMessage(
        conversationId: String,
        text: String,
        replyToId: String?,
        ownerDid: String?,
    ): String = ""

    override suspend fun enqueueBskyMessage(
        conversationId: String,
        text: String,
        replyToId: String?,
        ownerDid: String?,
    ): String = ""

    override suspend fun drainQueue(ownerDid: String?): OutboxDrainResult = OutboxDrainResult()

    override fun observePendingCount(ownerDid: String?): Flow<Int> = flowOf(0)

    override fun observeOutbox(ownerDid: String?): Flow<List<OutboxEntity>> = flowOf(emptyList())

    override suspend fun getActionById(id: String): OutboxEntity? = null

    override suspend fun removeAction(id: String) {
        // No-op fallback
    }

    override suspend fun retryAction(id: String) {
        // No-op fallback
    }

    override suspend fun clearCompleted(ownerDid: String?) {
        // No-op fallback
    }
}
