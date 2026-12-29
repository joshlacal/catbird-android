package blue.catbird.data.repository

import blue.catbird.domain.model.adjustDisplayCount
import blue.catbird.domain.model.pixelDimensions
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.entities.FeedCursorEntity
import blue.catbird.data.local.entities.toEntity
import blue.catbird.data.mapper.toDomain
import blue.catbird.domain.model.*
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.*
import blue.catbird.petrel.generated.*
// Import aliases to disambiguate standalone types from self-referencing union wrappers.
// The generated union wrappers (e.g. AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedImagesView)
// have a `value` property whose type resolves to the wrapper itself (name collision), so we
// cast through these aliases to reach the actual data-carrying standalone types.
import blue.catbird.petrel.generated.AppBskyEmbedImagesView as StandaloneImagesView
import blue.catbird.petrel.generated.AppBskyEmbedExternalView as StandaloneExternalView
import blue.catbird.petrel.generated.AppBskyEmbedVideoView as StandaloneVideoView
import blue.catbird.petrel.generated.AppBskyEmbedRecordView as StandaloneRecordView
import blue.catbird.petrel.generated.AppBskyEmbedRecordWithMediaView as StandaloneRecordWithMediaView
import blue.catbird.domain.model.AuthorModerationState
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecord as StandaloneRecordViewRecord
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewNotFound as StandaloneRecordViewNotFound
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewBlocked as StandaloneRecordViewBlocked
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewDetached as StandaloneRecordViewDetached
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.*
import timber.log.Timber
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import blue.catbird.services.moderation.moderationAltTexts
import blue.catbird.data.local.entities.toReadablePost
import blue.catbird.data.mapper.toDomainLiveStatus

/**
 * Repository providing access to AT Protocol feed data.
 *
 * All API calls go through the Petrel Kotlin [ATProtoClient]. Results are
 * mapped from generated Petrel types to app-level [FeedPost] domain models.
 */
interface FeedRepository {
    fun getFeed(
        descriptor: blue.catbird.domain.feed.FeedDescriptor,
        cursor: String? = null,
        limit: Int = 30,
    ): Flow<FeedState>

    suspend fun peekLatest(descriptor: blue.catbird.domain.feed.FeedDescriptor): FeedPost?

    fun getTimeline(
        cursor: String? = null,
        limit: Int = 50,
    ): Flow<FeedState>

    fun getCustomFeed(
        feedUri: String,
        cursor: String? = null,
        limit: Int = 50,
    ): Flow<FeedState>

    fun getAuthorFeed(
        actor: String,
        cursor: String? = null,
        limit: Int = 50,
    ): Flow<FeedState>

    /** Reactive saved-feeds stream (server array order, pinned partition first). */
    fun observeSavedFeeds(): Flow<List<SavedFeed>>

    suspend fun getSavedFeeds(): Result<List<SavedFeed>>

    suspend fun likePost(
        uri: String,
        cid: String,
    ): Result<String>

    suspend fun unlikePost(likeUri: String): Result<Unit>

    suspend fun repost(
        uri: String,
        cid: String,
    ): Result<String>

    suspend fun deleteRepost(repostUri: String): Result<Unit>

    suspend fun deletePost(uri: String): Result<Unit>

    suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView>

    suspend fun getPopularFeedGenerators(
        limit: Int = 50,
        cursor: String? = null,
    ): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>>
}

@Singleton
class FeedRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val cachedPostDao: CachedPostDao,
        private val feedCursorDao: FeedCursorDao,
        private val preferencesRepository: blue.catbird.data.prefs.PreferencesRepository,
        private val feedSourceFactory: blue.catbird.data.feed.FeedSourceFactory,
    ) : FeedRepository {
        companion object {
            private const val TAG = "FeedRepository"
        }

        /**
         * Reactive saved-feeds stream driven by server-synced preferences.
         * Pinned entries first (array order), then unpinned; the built-in
         * "timeline" entry is filtered out (the home bar renders it as "Following").
         */
        override fun observeSavedFeeds(): Flow<List<SavedFeed>> =
            preferencesRepository.preferences.map { prefs ->
                prefs.savedFeeds
                    .filter { it.type != blue.catbird.data.prefs.model.SavedFeedType.TIMELINE }
                    .sortedWith(compareByDescending<blue.catbird.data.prefs.model.SavedFeed> { it.pinned })
                    .map { SavedFeed(id = it.id, type = it.type.name.lowercase(), value = it.value, pinned = it.pinned) }
            }

        // ── Generic Feed (FeedDescriptor) ──────────────────────────────────────

        override fun getFeed(
            descriptor: blue.catbird.domain.feed.FeedDescriptor,
            cursor: String?,
            limit: Int,
        ): Flow<FeedState> =
            flow {
                val ownerDid = currentUserDidOrNull() ?: "anonymous"
                val feedKey = descriptor.key
                val isInitialLoad = cursor == null
                var cachedEmitted = false

                if (isInitialLoad) {
                    val cachedEntities =
                        try {
                            cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            Timber.w(e, "Failed to read cached posts for $feedKey")
                            emptyList()
                        }

                    if (cachedEntities.isNotEmpty()) {
                        val domainPosts = cachedEntities.mapNotNull { it.toReadablePost() }
                        val savedCursor =
                            try {
                                feedCursorDao.getCursor(feedKey, ownerDid)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                null
                            }
                        emit(
                            FeedState.Success(
                                posts = domainPosts,
                                cursor = savedCursor?.cursor,
                                hasMore = savedCursor?.hasMore ?: true,
                            ),
                        )
                        cachedEmitted = true
                    } else {
                        emit(FeedState.Loading)
                    }
                }

                try {
                    val source = feedSourceFactory.create(descriptor)
                    val result = source.fetch(cursor = cursor, limit = limit)
                    val domainPosts = result.posts
                    val nextCursor = result.cursor

                    try {
                        if (isInitialLoad) {
                            val entities =
                                domainPosts.mapIndexed { index, post ->
                                    post.toEntity(feedKey, ownerDid, index)
                                }
                            cachedPostDao.replaceFeed(feedKey, ownerDid, entities)
                            feedCursorDao.setCursor(
                                FeedCursorEntity(
                                    feedKey = feedKey,
                                    ownerDid = ownerDid,
                                    cursor = nextCursor,
                                    hasMore = nextCursor != null,
                                ),
                            )
                        } else {
                            val currentCount = cachedPostDao.getPostCount(feedKey, ownerDid)
                            val entities =
                                domainPosts.mapIndexed { index, post ->
                                    post.toEntity(feedKey, ownerDid, currentCount + index)
                                }
                            cachedPostDao.insertPosts(entities)
                            feedCursorDao.setCursor(
                                FeedCursorEntity(
                                    feedKey = feedKey,
                                    ownerDid = ownerDid,
                                    cursor = nextCursor,
                                    hasMore = nextCursor != null,
                                ),
                            )
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Timber.e(e, "Failed to persist feed posts to cache for $feedKey")
                    }

                    emit(
                        FeedState.Success(
                            posts = domainPosts,
                            cursor = nextCursor,
                            hasMore = nextCursor != null,
                        ),
                    )
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Timber.e(e, "getFeed failed for $feedKey")
                    if (!cachedEmitted) {
                        val cached =
                            try {
                                cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
                            } catch (ex: Exception) {
                                if (ex is CancellationException) throw ex
                                emptyList()
                            }
                        if (cached.isNotEmpty()) {
                            emit(
                                FeedState.Success(
                                    posts = cached.mapNotNull { it.toReadablePost() },
                                    cursor = null,
                                    hasMore = false,
                                ),
                            )
                        } else {
                            emit(FeedState.Error(e.message ?: "Unknown error"))
                        }
                    }
                }
            }

        override suspend fun peekLatest(descriptor: blue.catbird.domain.feed.FeedDescriptor): FeedPost? {
            return try {
                val source = feedSourceFactory.create(descriptor)
                source.peekLatest()
            } catch (e: Exception) {
                Timber.w(e, "peekLatest failed for ${descriptor.key}")
                null
            }
        }

        // ── Delegating overloads ──────────────────────────────────────────────

        override fun getTimeline(
            cursor: String?,
            limit: Int,
        ): Flow<FeedState> = getFeed(blue.catbird.domain.feed.FeedDescriptor.Following, cursor, limit)

        override fun getCustomFeed(
            feedUri: String,
            cursor: String?,
            limit: Int,
        ): Flow<FeedState> =
            if (feedUri.contains("/app.bsky.graph.list/")) {
                getFeed(
                    blue.catbird.domain.feed.FeedDescriptor
                        .ListFeed(feedUri),
                    cursor,
                    limit,
                )
            } else {
                getFeed(
                    blue.catbird.domain.feed.FeedDescriptor
                        .Feedgen(feedUri),
                    cursor,
                    limit,
                )
            }

        override fun getAuthorFeed(
            actor: String,
            cursor: String?,
            limit: Int,
        ): Flow<FeedState> =
            getFeed(
                blue.catbird.domain.feed.FeedDescriptor
                    .Author(actor, blue.catbird.domain.feed.AuthorFilter.POSTS_AND_AUTHOR_THREADS),
                cursor,
                limit,
            )
        // ── Saved feeds (feed picker) ──────────────────────────────────────────

        override suspend fun getSavedFeeds(): Result<List<SavedFeed>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.actor.getPreferences(
                        AppBskyActorGetPreferencesParameters(),
                    )
                val data =
                    response.data
                        ?: throw IllegalStateException("No data in getPreferences response (code ${response.responseCode})")

                // The "timeline" item is the built-in Following feed — the picker renders
                // it as a hardcoded row, so surfacing the raw pref item would show its
                // opaque TID as a feed name.
                val items =
                    data.preferences
                        .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.SavedFeedsPrefV2>()
                        .flatMap { pref -> pref.value.items }
                        .filter { it.type != "timeline" }

                // Hydrate feed generator metadata (displayName, avatar)
                val feedUris =
                    items
                        .filter { it.type == "feed" }
                        .map { ATProtocolURI(it.value) }

                val generatorMap =
                    if (feedUris.isNotEmpty()) {
                        try {
                            val genResponse =
                                atProtoClient.app.bsky.feed.getFeedGenerators(
                                    AppBskyFeedGetFeedGeneratorsParameters(feeds = feedUris),
                                )
                            genResponse.data?.feeds?.associateBy { it.uri.toString() } ?: emptyMap()
                        } catch (e: Exception) {
                            Timber.w(e, "Failed to hydrate feed generators")
                            emptyMap()
                        }
                    } else {
                        emptyMap()
                    }

                // Hydrate list metadata (name, avatar) — lists aren't feed generators, so
                // they need per-URI getList calls (saved lists are rare; usually 0-3).
                val listMap =
                    items
                        .filter { it.type == "list" }
                        .mapNotNull { item ->
                            try {
                                val listResponse =
                                    atProtoClient.app.bsky.graph.getList(
                                        AppBskyGraphGetListParameters(list = ATProtocolURI(item.value), limit = 1),
                                    )
                                listResponse.data?.list?.let { item.value to it }
                            } catch (e: Exception) {
                                Timber.w(e, "Failed to hydrate list %s", item.value)
                                null
                            }
                        }.toMap()

                items.map { feed ->
                    val gen = generatorMap[feed.value]
                    val list = listMap[feed.value]
                    SavedFeed(
                        id = feed.id,
                        type = feed.type,
                        value = feed.value,
                        pinned = feed.pinned,
                        // Fall back to the record rkey (often readable, e.g. "whats-hot")
                        // rather than null — the picker would otherwise show the pref item's
                        // opaque TID.
                        displayName = gen?.displayName ?: list?.name ?: feed.value.substringAfterLast('/'),
                        avatarUrl = gen?.avatar?.toString() ?: list?.avatar?.toString(),
                    )
                }
            }.onFailure { Timber.e(it, "getSavedFeeds failed") }

        // ── Like / Unlike ─────────────────────────────────────────────────────

        override suspend fun likePost(
            uri: String,
            cid: String,
        ): Result<String> =
            runCatching {
                val repo = currentUserDid()
                val record =
                    buildJsonObject {
                        put("\$type", "app.bsky.feed.like")
                        putJsonObject("subject") {
                            put("uri", uri)
                            put("cid", cid)
                        }
                        put("createdAt", nowIso8601())
                    }
                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(repo),
                            collection = NSID("app.bsky.feed", "like"),
                            record = record,
                        ),
                    )
                val likeUri = response.data?.uri?.value ?: throw IllegalStateException("No URI in createRecord response")
                try {
                    val existing = cachedPostDao.getPostByUri(uri, repo)
                    if (existing != null) {
                        cachedPostDao.updateLikeStatus(
                            postUri = uri,
                            ownerDid = repo,
                            isLiked = true,
                            likeCount = existing.likeCount.adjustDisplayCount(1),
                            likeUri = likeUri,
                        )
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Failed to update like status in cache")
                }
                likeUri
            }.onFailure { Timber.e(it, "likePost failed") }

        override suspend fun unlikePost(likeUri: String): Result<Unit> =
            runCatching {
                deleteRecord(likeUri, "app.bsky.feed.like")
            }.onFailure { Timber.e(it, "unlikePost failed") }

        // ── Repost / Delete repost ────────────────────────────────────────────

        override suspend fun repost(
            uri: String,
            cid: String,
        ): Result<String> =
            runCatching {
                val repo = currentUserDid()
                val record =
                    buildJsonObject {
                        put("\$type", "app.bsky.feed.repost")
                        putJsonObject("subject") {
                            put("uri", uri)
                            put("cid", cid)
                        }
                        put("createdAt", nowIso8601())
                    }
                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(repo),
                            collection = NSID("app.bsky.feed", "repost"),
                            record = record,
                        ),
                    )
                val repostUri = response.data?.uri?.value ?: throw IllegalStateException("No URI in createRecord response")
                try {
                    val existing = cachedPostDao.getPostByUri(uri, repo)
                    if (existing != null) {
                        cachedPostDao.updateRepostStatus(
                            postUri = uri,
                            ownerDid = repo,
                            isReposted = true,
                            repostCount = existing.repostCount.adjustDisplayCount(1),
                            repostUri = repostUri,
                        )
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Failed to update repost status in cache")
                }
                repostUri
            }.onFailure { Timber.e(it, "repost failed") }

        override suspend fun deleteRepost(repostUri: String): Result<Unit> =
            runCatching {
                deleteRecord(repostUri, "app.bsky.feed.repost")
            }.onFailure { Timber.e(it, "deleteRepost failed") }

        // ── Delete post ───────────────────────────────────────────────────────

        override suspend fun deletePost(uri: String): Result<Unit> =
            runCatching {
                deleteRecord(uri, "app.bsky.feed.post")
            }.onFailure { Timber.e(it, "deletePost failed") }

        // ── Private helpers ───────────────────────────────────────────────────

        private suspend fun deleteRecord(
            recordUri: String,
            collection: String,
        ) {
            val atUri = ATProtocolURI(recordUri)
            val rkey = atUri.value.substringAfterLast("/")
            val repo = atUri.value.removePrefix("at://").substringBefore("/")
            atProtoClient.com.atproto.repo.deleteRecord(
                ComAtprotoRepoDeleteRecordInput(
                    repo = ATIdentifier.parse(repo),
                    collection = NSID.parse(collection),
                    rkey = rkey,
                ),
            )
        }

        private fun currentUserDid(): String {
            return atProtoClient.getDid()
                ?: throw IllegalStateException("Not authenticated – no DID available")
        }

        private fun currentUserDidOrNull(): String? {
            return try {
                atProtoClient.getDid()?.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                null
            }
        }

        private fun nowIso8601(): String = ISO_8601_UTC_FORMATTER.format(Instant.now())

        override suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.feed.getFeedGenerator(
                        AppBskyFeedGetFeedGeneratorParameters(feed = ATProtocolURI(feedUri)),
                    )
                response.data?.view
                    ?: throw IllegalStateException("Failed to load feed generator (code ${response.responseCode})")
            }.onFailure { Timber.e(it, "getFeedGenerator failed") }

        override suspend fun getPopularFeedGenerators(
            limit: Int,
            cursor: String?,
        ): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.unspecced.getPopularFeedGenerators(
                        AppBskyUnspeccedGetPopularFeedGeneratorsParameters(limit = limit, cursor = cursor),
                    )
                val data =
                    response.data
                        ?: throw IllegalStateException("Failed to get popular feed generators (code ${response.responseCode})")
                data.feeds to data.cursor
            }.onFailure { Timber.e(it, "getPopularFeedGenerators failed") }
    }

// ==========================================================================
// Petrel → Domain mapping extensions
// ==========================================================================

private val ISO_8601_UTC_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC)

internal fun AppBskyFeedDefsFeedViewPost.toDomainModel(): FeedPost? {
    return try {
        val pv = post
        val recordObj = pv.record as? JsonObject
        val text = (recordObj?.get("text") as? JsonPrimitive)?.contentOrNull ?: ""

        // Thread-context extraction (QA-3). Only hydrated PostView parents/roots can
        // be rendered as stacked slices; NotFound/Blocked unions fall back to SINGLE.
        val parentPv = (reply?.parent as? AppBskyFeedDefsReplyRefParentUnion.PostView)?.value
        val rootPv = (reply?.root as? AppBskyFeedDefsReplyRefRootUnion.PostView)?.value
        // The parent's own reply-parent URI decides whether the root→parent hop is
        // contiguous or truncated (mirrors iOS FeedTuner.isIncompleteThread).
        val parentReplyParentUri =
            (
                (
                    (
                        (parentPv?.record as? JsonObject)
                            ?.get("reply") as? JsonObject
                    )?.get("parent") as? JsonObject
                )?.get("uri") as? JsonPrimitive
            )?.contentOrNull

        val sliceKind =
            determineSliceKind(
                isRepostOrPin = reason != null,
                parentUri = parentPv?.uri?.value,
                rootUri = rootPv?.uri?.value,
                parentReplyParentUri = parentReplyParentUri,
            )

        FeedPost(
            uri = pv.uri.value,
            cid = pv.cid.value,
            author = pv.author.toDomainModel(),
            text = text,
            indexedAt = pv.indexedAt.value,
            replyCount = pv.replyCount?.toDisplayCount() ?: 0,
            repostCount = pv.repostCount?.toDisplayCount() ?: 0,
            likeCount = pv.likeCount?.toDisplayCount() ?: 0,
            quoteCount = pv.quoteCount?.toDisplayCount() ?: 0,
            isLiked = pv.viewer?.like != null,
            isReposted = pv.viewer?.repost != null,
            isBookmarked = pv.viewer?.bookmarked == true,
            likeUri = pv.viewer?.like?.value,
            repostUri = pv.viewer?.repost?.value,
            embed = pv.postEmbed(),
            labels = pv.labels?.map { it.toDomainModel() } ?: emptyList(),
            authorModeration = pv.author.toAuthorModerationState(),
            reason = reason?.toDomainModel(),
            reply = reply?.toDomainModel(),
            parentPost = if (sliceKind != ThreadSliceKind.SINGLE) parentPv?.toThreadContext() else null,
            rootPost =
                if (sliceKind == ThreadSliceKind.ROOT_PARENT_REPLY ||
                    sliceKind == ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY
                ) {
                    rootPv?.toThreadContext()
                } else {
                    null
                },
            sliceKind = sliceKind,
            isPinned = reason?.toDomainModel() is FeedReason.Pin,
            facets = pv.postFacets(),
            recordTags = parseRecordTags(pv.record),
            createdAt = (recordObj?.get("createdAt") as? JsonPrimitive)?.contentOrNull,
            viewerReplyDisabled = pv.viewer?.replyDisabled == true,
            viewerEmbeddingDisabled = pv.viewer?.embeddingDisabled == true,
        )
    } catch (e: Exception) {
        Timber.e(e, "Failed to map FeedViewPost")
        null
    }
}

/** Builds a lightweight thread-context copy from a hydrated PostView. */
internal fun AppBskyFeedDefsPostView.toThreadContext(): ThreadContextPost {
    val text = ((record as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull ?: ""
    return ThreadContextPost(
        uri = uri.value,
        cid = cid.value,
        author = author.toDomainModel(),
        text = text,
        indexedAt = indexedAt.value,
        facets = postFacets(),
        moderation =
            FeedModerationMetadata(
                labels = labels.orEmpty().map { it.toDomainModel() },
                author = author.toAuthorModerationState(),
                recordTags = parseRecordTags(record),
                altTexts = embed?.toDomainModel().moderationAltTexts(),
            ),
        viewerReplyDisabled = viewer?.replyDisabled == true,
        viewerEmbeddingDisabled = viewer?.embeddingDisabled == true,
    )
}

/**
 * Decides how a feed reply renders its surrounding thread context. Pure logic,
 * mirrors iOS `FeedTuner.createSlice`:
 *  - reposts/pins never stack (they keep their reason header instead);
 *  - no viewable parent → standalone;
 *  - root == parent (or no distinct root) → 2-stack parent+reply;
 *  - distinct root → 3-stack, truncated when the parent's parent isn't the root.
 */
internal fun determineSliceKind(
    isRepostOrPin: Boolean,
    parentUri: String?,
    rootUri: String?,
    parentReplyParentUri: String?,
): ThreadSliceKind {
    if (isRepostOrPin) return ThreadSliceKind.SINGLE
    if (parentUri == null) return ThreadSliceKind.SINGLE
    if (rootUri == null || rootUri == parentUri) return ThreadSliceKind.PARENT_REPLY
    // Distinct root: contiguous only when we know the parent replies directly to
    // the root. Unknown parent-parent (null) is treated as contiguous, matching iOS.
    val truncated = parentReplyParentUri != null && parentReplyParentUri != rootUri
    return if (truncated) ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY else ThreadSliceKind.ROOT_PARENT_REPLY
}

internal fun mapFeedPage(feed: List<AppBskyFeedDefsFeedViewPost>): List<FeedPost> = feed.mapNotNull { it.toDomainModel() }

/** Pure page-level dedupe (see [mapFeedPage]). Preserves feed order. */
internal fun dedupeThreadSlices(posts: List<FeedPost>): List<FeedPost> {
    val embeddedUris = HashSet<String>()
    for (p in posts) {
        when (p.sliceKind) {
            ThreadSliceKind.SINGLE -> {}
            ThreadSliceKind.PARENT_REPLY -> p.parentPost?.let { embeddedUris.add(it.uri) }
            ThreadSliceKind.ROOT_PARENT_REPLY,
            ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY,
            -> {
                p.parentPost?.let { embeddedUris.add(it.uri) }
                p.rootPost?.let { embeddedUris.add(it.uri) }
            }
        }
    }
    if (embeddedUris.isEmpty()) return posts
    return posts.filterNot { it.uri in embeddedUris }
}

internal fun AppBskyActorDefsProfileViewBasic.toDomainModel(): FeedAuthor =
    FeedAuthor(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        avatarUrl = avatar?.toString(),
        verification = verification?.toDomain(),
        status = status?.toDomainLiveStatus(),
    )

internal fun AppBskyActorDefsProfileViewBasic.toAuthorModerationState(): AuthorModerationState {
    val v = viewer
    return AuthorModerationState(
        muted = v?.muted == true,
        mutedByListUri = v?.mutedByList?.uri?.toString(),
        mutedByListName = v?.mutedByList?.name,
        blockedBy = v?.blockedBy == true,
        blockingUri = v?.blocking?.toString(),
        blockingByListUri = v?.blockingByList?.uri?.toString(),
        followingUri = v?.following?.toString(),
        labels = labels?.map { it.toDomainModel() } ?: emptyList(),
    )
}

@Suppress("UNCHECKED_CAST")
internal fun AppBskyFeedDefsFeedViewPostReasonUnion.toDomainModel(): FeedReason? =
    when (this) {
        is AppBskyFeedDefsFeedViewPostReasonUnion.ReasonRepost -> {
            val reason = value
            FeedReason.Repost(
                by = reason.`by`.toDomainModel(),
                indexedAt = reason.indexedAt.value,
            )
        }
        is AppBskyFeedDefsFeedViewPostReasonUnion.ReasonPin ->
            FeedReason.Pin
        is AppBskyFeedDefsFeedViewPostReasonUnion.Unexpected -> null
    }

@Suppress("UNCHECKED_CAST")
internal fun AppBskyFeedDefsReplyRef.toDomainModel(): FeedReplyRef {
    val parentUnion = parent
    var parentAuthor: FeedAuthor? = null
    var parentUri: String? = null
    when (parentUnion) {
        is AppBskyFeedDefsReplyRefParentUnion.PostView -> {
            val pv = parentUnion.value
            parentAuthor = pv.author.toDomainModel()
            parentUri = pv.uri.value
        }
        else -> {}
    }
    val rootUnion = root
    var rootAuthor: FeedAuthor? = null
    var rootUri: String? = null
    when (rootUnion) {
        is AppBskyFeedDefsReplyRefRootUnion.PostView -> {
            val pv = rootUnion.value
            rootAuthor = pv.author.toDomainModel()
            rootUri = pv.uri.value
        }
        else -> {}
    }
    return FeedReplyRef(
        parentAuthor = parentAuthor,
        rootAuthor = rootAuthor,
        parentUri = parentUri,
        rootUri = rootUri,
    )
}

@Suppress("UNCHECKED_CAST")
internal fun AppBskyFeedDefsPostViewEmbedUnion.toDomainModel(): FeedEmbed? =
    when (this) {
        is AppBskyFeedDefsPostViewEmbedUnion.View -> {
            val iv = value as StandaloneImagesView
            FeedEmbed.Images(
                images =
                    iv.images.map { img ->
                        FeedImage(
                            thumb = img.thumb.toString(),
                            fullsize = img.fullsize.toString(),
                            alt = img.alt,
                            aspectRatio = img.aspectRatio?.pixelDimensions(),
                        )
                    },
            )
        }

        is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedExternalView -> {
            val ev = value as StandaloneExternalView
            FeedEmbed.External(
                link =
                    ExternalLink(
                        uri = ev.external.uri.toString(),
                        title = ev.external.title,
                        description = ev.external.description,
                        thumb = ev.external.thumb?.toString(),
                    ),
            )
        }

        is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordView -> {
            val rv = value as StandaloneRecordView
            rv.record.toQuoteEmbed()
        }

        is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordWithMediaView -> {
            val rwm = value as StandaloneRecordWithMediaView
            val quoteEmbed = rwm.record.record.toQuoteEmbed()
            val mediaEmbed = rwm.media.toMediaEmbed()
            if (quoteEmbed is FeedEmbed.Record && mediaEmbed != null) {
                FeedEmbed.RecordWithMedia(post = quoteEmbed.post, media = mediaEmbed)
            } else if (quoteEmbed is FeedEmbed.LinkedRecord) {
                quoteEmbed.copy(media = mediaEmbed)
            } else {
                quoteEmbed ?: mediaEmbed
            }
        }

        is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedVideoView -> {
            val vv = value as StandaloneVideoView
            FeedEmbed.Video(
                thumbnail = vv.thumbnail?.toString(),
                playlist = vv.playlist.toString(),
                alt = vv.alt,
                aspectRatio = vv.aspectRatio?.pixelDimensions(),
                isGifPresentation = vv.presentation?.toString() == "gif",
            )
        }

        is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedGalleryView ->
            value.toGalleryImages()

        is AppBskyFeedDefsPostViewEmbedUnion.Unexpected ->
            stickerProjection(value) ?: FeedEmbed.Unknown("unexpected")
    }

private fun AppBskyEmbedGalleryView.toGalleryImages(): FeedEmbed.Images? {
    val images =
        items.mapNotNull { item ->
            val image = (item as? AppBskyEmbedGalleryViewItemsUnion.ViewImage)?.value ?: return@mapNotNull null
            FeedImage(
                thumb = image.thumbnail.toString(),
                fullsize = image.fullsize.toString(),
                alt = image.alt,
                aspectRatio = image.aspectRatio.pixelDimensions(),
            )
        }
    return if (images.isEmpty()) null else FeedEmbed.Images(images)
}

@Suppress("UNCHECKED_CAST")
private fun AppBskyEmbedRecordViewRecordUnion.toQuoteEmbed(): FeedEmbed? {
    return when (this) {
        is AppBskyEmbedRecordViewRecordUnion.ViewRecord -> {
            val rec = value as StandaloneRecordViewRecord
            if (rec.uri.collection == "ing.dasl.masl") return toLinkedRecord()
            val text = ((rec.value as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull ?: ""
            val canRender = rec.labels.isNullOrEmpty() && rec.author.labels.isNullOrEmpty() && rec.author.canShowBluemoji()
            val nested = rec.embeds?.firstOrNull()
            val media = if (nested == null) recordSticker(rec.value) else nested.toNestedEmbed()
            FeedEmbed.Record(
                post =
                    QuotePost(
                        uri = rec.uri.value,
                        cid = rec.cid.value,
                        author = rec.author.toDomainModel(),
                        text = text,
                        indexedAt = rec.indexedAt.value,
                        embed = media?.takeUnless { it is FeedEmbed.Sticker && !canRender },
                        facets = parseRecordFacets(rec.value).filterNot { it.feature is FacetFeature.Bluemoji && !canRender },
                    ),
            )
        }
        is AppBskyEmbedRecordViewRecordUnion.ViewNotFound -> {
            val nf = value as StandaloneRecordViewNotFound
            FeedEmbed.Record(
                post =
                    QuotePost(
                        uri = nf.uri.value,
                        cid = "",
                        author = FeedAuthor("", "", null, null),
                        text = "",
                        indexedAt = "",
                        embed = null,
                        isNotFound = true,
                    ),
            )
        }
        is AppBskyEmbedRecordViewRecordUnion.ViewBlocked -> {
            val bl = value as StandaloneRecordViewBlocked
            FeedEmbed.Record(
                post =
                    QuotePost(
                        uri = bl.uri.value,
                        cid = "",
                        author = FeedAuthor("", "", null, null),
                        text = "",
                        indexedAt = "",
                        embed = null,
                        isBlocked = true,
                    ),
            )
        }
        is AppBskyEmbedRecordViewRecordUnion.ViewDetached -> {
            val dt = value as StandaloneRecordViewDetached
            FeedEmbed.Record(
                post =
                    QuotePost(
                        uri = dt.uri.value,
                        cid = "",
                        author = FeedAuthor("", "", null, null),
                        text = "",
                        indexedAt = "",
                        embed = null,
                        isDetached = true,
                    ),
            )
        }
        else -> toLinkedRecord()
    }
}

@Suppress("UNCHECKED_CAST")
private fun AppBskyEmbedRecordViewRecordEmbedsUnion.toNestedEmbed(): FeedEmbed? =
    when (this) {
        is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedGalleryView -> value.toGalleryImages()
        is AppBskyEmbedRecordViewRecordEmbedsUnion.Unexpected -> stickerProjection(value)
        is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedRecordWithMediaView -> value.media.toMediaEmbed()
        is AppBskyEmbedRecordViewRecordEmbedsUnion.View -> {
            val iv = value as StandaloneImagesView
            FeedEmbed.Images(
                images =
                    iv.images.map { img ->
                        FeedImage(
                            thumb = img.thumb.toString(),
                            fullsize = img.fullsize.toString(),
                            alt = img.alt,
                            aspectRatio = img.aspectRatio?.pixelDimensions(),
                        )
                    },
            )
        }
        is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedExternalView -> {
            val ev = value as StandaloneExternalView
            FeedEmbed.External(
                link =
                    ExternalLink(
                        uri = ev.external.uri.toString(),
                        title = ev.external.title,
                        description = ev.external.description,
                        thumb = ev.external.thumb?.toString(),
                    ),
            )
        }
        is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedVideoView -> {
            val vv = value as StandaloneVideoView
            FeedEmbed.Video(
                thumbnail = vv.thumbnail?.toString(),
                playlist = vv.playlist.toString(),
                alt = vv.alt,
                aspectRatio = vv.aspectRatio?.pixelDimensions(),
                isGifPresentation = vv.presentation?.toString() == "gif",
            )
        }
        else -> null
    }

@Suppress("UNCHECKED_CAST")
private fun AppBskyEmbedRecordWithMediaViewMediaUnion.toMediaEmbed(): FeedEmbed? =
    when (this) {
        is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedGalleryView -> value.toGalleryImages()
        is AppBskyEmbedRecordWithMediaViewMediaUnion.View -> {
            val iv = value as StandaloneImagesView
            FeedEmbed.Images(
                images =
                    iv.images.map { img ->
                        FeedImage(
                            thumb = img.thumb.toString(),
                            fullsize = img.fullsize.toString(),
                            alt = img.alt,
                            aspectRatio = img.aspectRatio?.pixelDimensions(),
                        )
                    },
            )
        }
        is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedExternalView -> {
            val ev = value as StandaloneExternalView
            FeedEmbed.External(
                link =
                    ExternalLink(
                        uri = ev.external.uri.toString(),
                        title = ev.external.title,
                        description = ev.external.description,
                        thumb = ev.external.thumb?.toString(),
                    ),
            )
        }
        is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedVideoView -> {
            val vv = value as StandaloneVideoView
            FeedEmbed.Video(
                thumbnail = vv.thumbnail?.toString(),
                playlist = vv.playlist.toString(),
                alt = vv.alt,
                aspectRatio = vv.aspectRatio?.pixelDimensions(),
                isGifPresentation = vv.presentation?.toString() == "gif",
            )
        }
        else -> null
    }
