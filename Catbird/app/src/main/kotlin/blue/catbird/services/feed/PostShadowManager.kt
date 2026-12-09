package blue.catbird.services.feed

import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ShadowUri {
    data object Pending : ShadowUri
    data class Set(val uri: String) : ShadowUri
    data object Cleared : ShadowUri
}

data class PostShadow(
    val likeUri: ShadowUri? = null,
    val repostUri: ShadowUri? = null,
    val bookmarked: Boolean? = null,
    val isDeleted: Boolean = false,
    val pinned: Boolean? = null,
    val optimisticReplyCount: Int? = null,
    val threadMuted: Boolean? = null,
    val detachedQuoteUris: Set<String>? = null
)

data class PostShadowEvent(
    val revision: Long,
    /** Mutated post URI, or null when [PostShadowManager.clearAll] was invoked. */
    val uri: String?,
)

@Singleton
class PostShadowManager @Inject constructor() {

    private val shadows = ConcurrentHashMap<String, PostShadow>()
    private val revCounter = AtomicLong(0)
    private val historyLock = Any()
    private val recentMutations = ArrayDeque<PostShadowEvent>(MAX_MUTATION_HISTORY)
    private var clearAllRevision: Long = 0L

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _lastEvent = MutableStateFlow(PostShadowEvent(revision = 0L, uri = null))
    val lastEvent: StateFlow<PostShadowEvent> = _lastEvent.asStateFlow()

    fun shadow(uri: String): PostShadow? = shadows[uri]

    fun update(uri: String, transform: (PostShadow) -> PostShadow) {
        shadows.compute(uri) { _, existing ->
            transform(existing ?: PostShadow())
        }
        val event = synchronized(historyLock) {
            val nextRev = revCounter.incrementAndGet()
            val ev = PostShadowEvent(revision = nextRev, uri = uri)
            if (recentMutations.size >= MAX_MUTATION_HISTORY) {
                recentMutations.removeFirst()
            }
            recentMutations.addLast(ev)
            ev
        }
        _lastEvent.value = event
        _revision.value = event.revision
    }

    fun clearAll() {
        shadows.clear()
        val event = synchronized(historyLock) {
            val nextRev = revCounter.incrementAndGet()
            clearAllRevision = nextRev
            recentMutations.clear()
            PostShadowEvent(revision = nextRev, uri = null)
        }
        _lastEvent.value = event
        _revision.value = event.revision
    }

    /**
     * Returns the set of post URIs mutated strictly after [sinceRevision] up to [upToRevision],
     * or null when a full resync is required (e.g., [clearAll] ran or the bounded history window
     * was exceeded).
     */
    fun changedUrisSince(sinceRevision: Long, upToRevision: Long = _revision.value): Set<String>? {
        if (upToRevision <= sinceRevision) return emptySet()
        synchronized(historyLock) {
            if (clearAllRevision > sinceRevision) return null
            val oldest = recentMutations.firstOrNull() ?: return null
            if (oldest.revision > sinceRevision + 1) return null
            val uris = HashSet<String>()
            for (event in recentMutations) {
                if (event.revision > sinceRevision && event.revision <= upToRevision) {
                    val mutatedUri = event.uri ?: return null
                    uris.add(mutatedUri)
                }
            }
            return uris
        }
    }

    companion object {
        internal const val MAX_MUTATION_HISTORY = 128
    }

    fun mergeInto(post: FeedPost): FeedPost? {
        val s = shadows[post.uri] ?: return post
        if (s.isDeleted) return null

        // Like count & uri math
        val serverIsLiked = post.likeUri != null
        val likePair: Pair<String?, Int> = when (s.likeUri) {
            null -> Pair(post.likeUri, post.likeCount)
            is ShadowUri.Pending -> {
                val delta = if (serverIsLiked) 0 else 1
                Pair(post.likeUri ?: "optimistic:like:pending", post.likeCount.adjustDisplayCount(delta))
            }
            is ShadowUri.Set -> {
                val delta = if (serverIsLiked) 0 else 1
                Pair(s.likeUri.uri, post.likeCount.adjustDisplayCount(delta))
            }
            is ShadowUri.Cleared -> {
                val delta = if (serverIsLiked) -1 else 0
                Pair(null, post.likeCount.adjustDisplayCount(delta))
            }
        }
        val finalLikeUri = likePair.first
        val finalLikeCount = likePair.second

        // Repost count & uri math
        val serverIsReposted = post.repostUri != null
        val repostPair: Pair<String?, Int> = when (s.repostUri) {
            null -> Pair(post.repostUri, post.repostCount)
            is ShadowUri.Pending -> {
                val delta = if (serverIsReposted) 0 else 1
                Pair(post.repostUri ?: "optimistic:repost:pending", post.repostCount.adjustDisplayCount(delta))
            }
            is ShadowUri.Set -> {
                val delta = if (serverIsReposted) 0 else 1
                Pair(s.repostUri.uri, post.repostCount.adjustDisplayCount(delta))
            }
            is ShadowUri.Cleared -> {
                val delta = if (serverIsReposted) -1 else 0
                Pair(null, post.repostCount.adjustDisplayCount(delta))
            }
        }
        val finalRepostUri = repostPair.first
        val finalRepostCount = repostPair.second

        val finalBookmarked = s.bookmarked ?: post.isBookmarked
        val finalThreadMuted = s.threadMuted ?: post.threadMuted
        val finalReplyCount = s.optimisticReplyCount ?: post.replyCount
        val finalPinned = s.pinned ?: post.isPinned

        val finalEmbed = mergeEmbedDetached(post.embed, s.detachedQuoteUris)

        return post.copy(
            likeUri = finalLikeUri,
            likeCount = finalLikeCount,
            isLiked = finalLikeUri != null,
            repostUri = finalRepostUri,
            repostCount = finalRepostCount,
            isReposted = finalRepostUri != null,
            isBookmarked = finalBookmarked,
            threadMuted = finalThreadMuted,
            replyCount = finalReplyCount,
            isPinned = finalPinned,
            embed = finalEmbed
        )
    }

    private fun mergeEmbedDetached(embed: FeedEmbed?, detachedQuoteUris: Set<String>?): FeedEmbed? {
        if (embed == null || detachedQuoteUris == null) return embed
        return when (embed) {
            is FeedEmbed.Record -> {
                if (embed.post.uri in detachedQuoteUris) {
                    FeedEmbed.Record(embed.post.copy(isDetached = true))
                } else if (detachedQuoteUris.isEmpty() && embed.post.isDetached) {
                    FeedEmbed.Record(embed.post.copy(isDetached = false))
                } else embed
            }
            is FeedEmbed.RecordWithMedia -> {
                if (embed.post.uri in detachedQuoteUris) {
                    FeedEmbed.RecordWithMedia(embed.post.copy(isDetached = true), embed.media)
                } else if (detachedQuoteUris.isEmpty() && embed.post.isDetached) {
                    FeedEmbed.RecordWithMedia(embed.post.copy(isDetached = false), embed.media)
                } else embed
            }
            else -> embed
        }
    }
}
