package blue.catbird.data.repository

import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class StrongRef(val uri: String, val cid: String)

sealed interface InteractionGate {
    data object Allowed : InteractionGate
    data object BlockedAuthor : InteractionGate
    data object ReplyDisabled : InteractionGate
    data object EmbeddingDisabled : InteractionGate
}

@Singleton
class PostInteractionRepository @Inject constructor(
    private val service: PostInteractionService,
    private val shadow: PostShadowManager,
) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun toggleLike(post: FeedPost, via: StrongRef? = null): Result<Unit> =
        locks.getOrPut(post.uri) { Mutex() }.withLock {
            val merged = shadow.mergeInto(post) ?: return@withLock Result.success(Unit)
            service.toggleLike(merged, via)
        }

    suspend fun toggleRepost(post: FeedPost, via: StrongRef? = null): Result<Unit> =
        locks.getOrPut(post.uri) { Mutex() }.withLock {
            val merged = shadow.mergeInto(post) ?: return@withLock Result.success(Unit)
            service.toggleRepost(merged, via)
        }

    suspend fun toggleBookmark(post: FeedPost): Result<Unit> =
        locks.getOrPut(post.uri) { Mutex() }.withLock {
            val merged = shadow.mergeInto(post) ?: return@withLock Result.success(Unit)
            service.toggleBookmark(merged)
        }

    fun canInteract(post: AppBskyFeedDefsPostView): InteractionGate {
        val authorViewer = post.author.viewer
        if (authorViewer?.blocking != null || authorViewer?.blockedBy == true || authorViewer?.blockingByList != null) {
            return InteractionGate.BlockedAuthor
        }
        if (post.viewer?.replyDisabled == true) {
            return InteractionGate.ReplyDisabled
        }
        if (post.viewer?.embeddingDisabled == true) {
            return InteractionGate.EmbeddingDisabled
        }
        return InteractionGate.Allowed
    }
}
