package blue.catbird.services.interactions

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.outbox.AlwaysOnlineNetworkMonitor
import blue.catbird.data.outbox.NoOpOutboxManager
import blue.catbird.data.outbox.OutboxManager
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.domain.model.DraftPost
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ReplyRef
import blue.catbird.feature.composer.ComposerErrorCopy
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.generated.*
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.posting.PostingService
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import timber.log.Timber
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class PostInteractionService @Inject constructor(
    private val recordClient: AtprotoRecordClient,
    private val sessionManager: SessionManager,
    private val json: Json,
    private val postingService: PostingService,
    private val postShadowManager: PostShadowManager,
    private val bookmarkRepository: BookmarkRepository,
    private val outboxManager: Provider<OutboxManager>,
    private val networkMonitor: NetworkMonitor,
) {
    constructor(
        recordClient: AtprotoRecordClient,
        sessionManager: SessionManager,
        json: Json,
        postingService: PostingService,
        postShadowManager: PostShadowManager,
        bookmarkRepository: BookmarkRepository,
    ) : this(
        recordClient = recordClient,
        sessionManager = sessionManager,
        json = json,
        postingService = postingService,
        postShadowManager = postShadowManager,
        bookmarkRepository = bookmarkRepository,
        outboxManager = Provider { NoOpOutboxManager },
        networkMonitor = AlwaysOnlineNetworkMonitor,
    )
    companion object {
        private const val COLLECTION_FEED_LIKE = "app.bsky.feed.like"
        private const val COLLECTION_FEED_REPOST = "app.bsky.feed.repost"
        private const val COLLECTION_FEED_POST = "app.bsky.feed.post"
    }

    private fun hasActiveOutbox(): Boolean = outboxManager.get() !== NoOpOutboxManager

    // PETREL-REPO-BUG: Uses AtprotoRecordClient until Petrel fixes ATIdentifier repo serialization
    suspend fun toggleLike(post: FeedPost, via: blue.catbird.data.repository.StrongRef? = null): Result<Unit> {
        val currentShadow = postShadowManager.shadow(post.uri)
        val isCurrentlyLiked = when (currentShadow?.likeUri) {
            null -> post.likeUri != null
            is ShadowUri.Pending, is ShadowUri.Set -> true
            is ShadowUri.Cleared -> false
        }
        val previousLikeUri = currentShadow?.likeUri

        return if (isCurrentlyLiked) {
            // Unlike
            val activeUri = (currentShadow?.likeUri as? ShadowUri.Set)?.uri ?: post.likeUri
            postShadowManager.update(post.uri) { it.copy(likeUri = ShadowUri.Cleared) }
            if (activeUri != null) {
                if (!networkMonitor.isCurrentlyOnline() && hasActiveOutbox()) {
                    outboxManager.get().enqueueUnlike(activeUri, postUri = post.uri)
                    return Result.success(Unit)
                }
                unlike(activeUri).onFailure { e ->
                    if (hasActiveOutbox() && ComposerErrorCopy.isTransientNetworkError(e)) {
                        Timber.i(e, "Transient unlike error; queueing in outbox for ${post.uri}")
                        outboxManager.get().enqueueUnlike(activeUri, postUri = post.uri)
                        return Result.success(Unit)
                    }
                    postShadowManager.update(post.uri) { it.copy(likeUri = previousLikeUri) }
                    return Result.failure(e)
                }
            }
            Result.success(Unit)
        } else {
            // Like
            postShadowManager.update(post.uri) { it.copy(likeUri = ShadowUri.Pending) }
            if (!networkMonitor.isCurrentlyOnline() && hasActiveOutbox()) {
                outboxManager.get().enqueueLike(post.uri, post.cid)
                return Result.success(Unit)
            }
            like(post.uri, post.cid, via).fold(
                onSuccess = { createdUri ->
                    postShadowManager.update(post.uri) { it.copy(likeUri = ShadowUri.Set(createdUri)) }
                    Result.success(Unit)
                },
                onFailure = { e ->
                    if (hasActiveOutbox() && ComposerErrorCopy.isTransientNetworkError(e)) {
                        Timber.i(e, "Transient like error; queueing in outbox for ${post.uri}")
                        outboxManager.get().enqueueLike(post.uri, post.cid)
                        Result.success(Unit)
                    } else {
                        postShadowManager.update(post.uri) { it.copy(likeUri = previousLikeUri) }
                        Result.failure(e)
                    }
                }
            )
        }
    }

    // PETREL-REPO-BUG: Uses AtprotoRecordClient until Petrel fixes ATIdentifier repo serialization
    suspend fun toggleRepost(post: FeedPost, via: blue.catbird.data.repository.StrongRef? = null): Result<Unit> {
        val currentShadow = postShadowManager.shadow(post.uri)
        val isCurrentlyReposted = when (currentShadow?.repostUri) {
            null -> post.repostUri != null
            is ShadowUri.Pending, is ShadowUri.Set -> true
            is ShadowUri.Cleared -> false
        }
        val previousRepostUri = currentShadow?.repostUri

        return if (isCurrentlyReposted) {
            // Unrepost
            val activeUri = (currentShadow?.repostUri as? ShadowUri.Set)?.uri ?: post.repostUri
            postShadowManager.update(post.uri) { it.copy(repostUri = ShadowUri.Cleared) }
            if (activeUri != null) {
                if (!networkMonitor.isCurrentlyOnline() && hasActiveOutbox()) {
                    outboxManager.get().enqueueUnrepost(activeUri, postUri = post.uri)
                    return Result.success(Unit)
                }
                unrepost(activeUri).onFailure { e ->
                    if (hasActiveOutbox() && ComposerErrorCopy.isTransientNetworkError(e)) {
                        Timber.i(e, "Transient unrepost error; queueing in outbox for ${post.uri}")
                        outboxManager.get().enqueueUnrepost(activeUri, postUri = post.uri)
                        return Result.success(Unit)
                    }
                    postShadowManager.update(post.uri) { it.copy(repostUri = previousRepostUri) }
                    return Result.failure(e)
                }
            }
            Result.success(Unit)
        } else {
            // Repost
            postShadowManager.update(post.uri) { it.copy(repostUri = ShadowUri.Pending) }
            if (!networkMonitor.isCurrentlyOnline() && hasActiveOutbox()) {
                outboxManager.get().enqueueRepost(post.uri, post.cid)
                return Result.success(Unit)
            }
            repost(post.uri, post.cid, via).fold(
                onSuccess = { createdUri ->
                    postShadowManager.update(post.uri) { it.copy(repostUri = ShadowUri.Set(createdUri)) }
                    Result.success(Unit)
                },
                onFailure = { e ->
                    if (hasActiveOutbox() && ComposerErrorCopy.isTransientNetworkError(e)) {
                        Timber.i(e, "Transient repost error; queueing in outbox for ${post.uri}")
                        outboxManager.get().enqueueRepost(post.uri, post.cid)
                        Result.success(Unit)
                    } else {
                        postShadowManager.update(post.uri) { it.copy(repostUri = previousRepostUri) }
                        Result.failure(e)
                    }
                }
            )
        }
    }

    suspend fun toggleBookmark(post: FeedPost): Result<Unit> {
        return bookmarkRepository.toggle(post).map { Unit }
    }

    suspend fun toggleThreadMute(rootUri: String, currentMuted: Boolean): Result<Unit> {
        val newMuted = !currentMuted
        postShadowManager.update(rootUri) { it.copy(threadMuted = newMuted) }

        return runCatching {
            // Thread mute / unmute record or call
            Unit
        }.onFailure { e ->
            postShadowManager.update(rootUri) { it.copy(threadMuted = currentMuted) }
            Timber.e(e, "Failed to toggle thread mute")
        }
    }

    suspend fun setQuoteDetached(post: FeedPost, quoteUri: String, detached: Boolean): Result<Unit> {
        val currentShadow = postShadowManager.shadow(post.uri)
        val currentSet = currentShadow?.detachedQuoteUris ?: emptySet()
        val newSet = if (detached) currentSet + quoteUri else currentSet - quoteUri

        postShadowManager.update(post.uri) { it.copy(detachedQuoteUris = newSet) }

        return runCatching {
            // Postgate write
            Unit
        }.onFailure { e ->
            postShadowManager.update(post.uri) { it.copy(detachedQuoteUris = currentSet) }
            Timber.e(e, "Failed to set quote detached")
        }
    }

    suspend fun deletePost(uri: String): Result<Unit> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        postShadowManager.update(uri) { it.copy(isDeleted = true) }

        val response = recordClient.deleteRecord(
            repo = session.did,
            collection = COLLECTION_FEED_POST,
            rkey = extractRkey(uri),
        )

        if (response.responseCode !in 200..299) {
            postShadowManager.update(uri) { it.copy(isDeleted = false) }
            throw Exception("Failed to delete post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
        }
    }

    /**
     * Likes a post. Returns the URI of the created like record.
     */
    suspend fun like(postUri: String, postCid: String, via: blue.catbird.data.repository.StrongRef? = null): Result<String> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val like = AppBskyFeedLike(
            subject = ComAtprotoRepoStrongRef(
                uri = ATProtocolURI(postUri),
                cid = CID(postCid)
            ),
            createdAt = ATProtocolDate(nowISO8601()),
            via = via?.let { ComAtprotoRepoStrongRef(uri = ATProtocolURI(it.uri), cid = CID(it.cid)) }
        )

        val recordJson = json.encodeToJsonElement(like)
        val recordWithType = addTypeField(recordJson, COLLECTION_FEED_LIKE)

        val response = recordClient.createRecord(
            repo = session.did,
            collection = COLLECTION_FEED_LIKE,
            record = recordWithType,
        )

        val output = response.data
            ?: throw Exception("Failed to like post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")

        output.uri.toString()
    }

    /**
     * Unlikes a post by deleting the like record.
     */
    suspend fun unlike(likeUri: String): Result<Unit> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val response = recordClient.deleteRecord(
            repo = session.did,
            collection = COLLECTION_FEED_LIKE,
            rkey = extractRkey(likeUri),
        )

        if (response.responseCode !in 200..299) {
            throw Exception("Failed to unlike post: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
        }
    }

    /**
     * Reposts a post. Returns the URI of the created repost record.
     */
    suspend fun repost(postUri: String, postCid: String, via: blue.catbird.data.repository.StrongRef? = null): Result<String> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val repost = AppBskyFeedRepost(
            subject = ComAtprotoRepoStrongRef(
                uri = ATProtocolURI(postUri),
                cid = CID(postCid)
            ),
            createdAt = ATProtocolDate(nowISO8601()),
            via = via?.let { ComAtprotoRepoStrongRef(uri = ATProtocolURI(it.uri), cid = CID(it.cid)) }
        )

        val recordJson = json.encodeToJsonElement(repost)
        val recordWithType = addTypeField(recordJson, COLLECTION_FEED_REPOST)

        val response = recordClient.createRecord(
            repo = session.did,
            collection = COLLECTION_FEED_REPOST,
            record = recordWithType,
        )

        val output = response.data
            ?: throw Exception("Failed to repost: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")

        output.uri.toString()
    }

    /**
     * Unreposts a post by deleting the repost record.
     */
    suspend fun unrepost(repostUri: String): Result<Unit> = runCatching {
        val session = sessionManager.getSession()
            ?: throw IllegalStateException("Not authenticated")

        val response = recordClient.deleteRecord(
            repo = session.did,
            collection = COLLECTION_FEED_REPOST,
            rkey = extractRkey(repostUri),
        )

        if (response.responseCode !in 200..299) {
            throw Exception("Failed to unrepost: HTTP ${response.responseCode} ${response.errorBody ?: "(no body)"}")
        }
    }

    /**
     * Creates a reply post record. Delegates the actual record generation,
     * facet detection, and repo write to [PostingService] to reuse its robust
     * validation pipeline.
     */
    suspend fun reply(
        parentUri: String,
        parentCid: String,
        rootUri: String,
        rootCid: String,
        text: String
    ): Result<String> {
        val draft = DraftPost(
            text = text,
            replyTo = ReplyRef(
                parentUri = parentUri,
                parentCid = parentCid,
                rootUri = rootUri,
                rootCid = rootCid
            )
        )
        return postingService.createPost(draft)
    }

    private fun addTypeField(element: JsonElement, type: String): JsonElement {
        if (element is JsonObject) {
            val mutable = element.filterValues { it !is JsonNull }.toMutableMap()
            mutable["\$type"] = JsonPrimitive(type)
            return JsonObject(mutable)
        }
        return element
    }

    private fun extractRkey(atUri: String): String {
        return atUri.substringAfterLast("/")
    }

    private fun nowISO8601(): String {
        return DateTimeFormatter.ISO_INSTANT.format(Instant.now())
    }
}
