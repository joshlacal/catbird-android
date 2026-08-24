package blue.catbird.data.repository

import blue.catbird.data.local.dao.CachedPostDao
import blue.catbird.data.local.dao.FeedCursorDao
import blue.catbird.data.local.entities.FeedCursorEntity
import blue.catbird.data.local.entities.toEntity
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
import blue.catbird.petrel.generated.AppBskyFeedDefsReasonRepost as StandaloneReasonRepost
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecord as StandaloneRecordViewRecord
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewNotFound as StandaloneRecordViewNotFound
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewBlocked as StandaloneRecordViewBlocked
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewDetached as StandaloneRecordViewDetached
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository providing access to AT Protocol feed data.
 *
 * All API calls go through the Petrel Kotlin [ATProtoClient]. Results are
 * mapped from generated Petrel types to app-level [FeedPost] domain models.
 */
interface FeedRepository {
  fun getTimeline(cursor: String? = null, limit: Int = 50): Flow<FeedState>
  fun getCustomFeed(feedUri: String, cursor: String? = null, limit: Int = 50): Flow<FeedState>
  fun getAuthorFeed(actor: String, cursor: String? = null, limit: Int = 50): Flow<FeedState>
  suspend fun getSavedFeeds(): Result<List<SavedFeed>>
  suspend fun likePost(uri: String, cid: String): Result<String>
  suspend fun unlikePost(likeUri: String): Result<Unit>
  suspend fun repost(uri: String, cid: String): Result<String>
  suspend fun deleteRepost(repostUri: String): Result<Unit>
  suspend fun deletePost(uri: String): Result<Unit>
  suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView>
  suspend fun getPopularFeedGenerators(limit: Int = 50, cursor: String? = null): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>>
}

@Singleton
class FeedRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
  private val cachedPostDao: CachedPostDao,
  private val feedCursorDao: FeedCursorDao,
) : FeedRepository {

  companion object {
    private const val TAG = "FeedRepository"
  }

  // ── Timeline ──────────────────────────────────────────────────────────

  override fun getTimeline(cursor: String?, limit: Int): Flow<FeedState> = flow {
    val ownerDid = currentUserDidOrNull() ?: "anonymous"
    val feedKey = "timeline"
    val isInitialLoad = cursor == null
    var cachedEmitted = false

    if (isInitialLoad) {
      // 1. Emit cached posts immediately (<50ms cold-start)
      val cachedEntities = try {
        cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
      } catch (e: Exception) {
        Timber.w(e, "Failed to read cached posts for $feedKey")
        emptyList()
      }

      if (cachedEntities.isNotEmpty()) {
        val domainPosts = cachedEntities.map { it.toDomainModel() }
        val savedCursor = try {
          feedCursorDao.getCursor(feedKey, ownerDid)
        } catch (e: Exception) {
          null
        }
        emit(
          FeedState.Success(
            posts = domainPosts,
            cursor = savedCursor?.cursor,
            hasMore = savedCursor?.hasMore ?: true,
          )
        )
        cachedEmitted = true
      } else {
        emit(FeedState.Loading)
      }
    }

    // 2. Network revalidation
    try {
      val response = atProtoClient.app.bsky.feed.getTimeline(
        AppBskyFeedGetTimelineParameters(limit = limit, cursor = cursor)
      )
      val data = response.data
      if (data == null) {
        if (!cachedEmitted) {
          emit(FeedState.Error("Failed to load timeline (code ${response.responseCode})"))
        }
        return@flow
      }

      val domainPosts = mapFeedPage(data.feed)

      // 3. Atomically update Room cache
      try {
        if (isInitialLoad) {
          val entities = domainPosts.mapIndexed { index, post ->
            post.toEntity(feedKey, ownerDid, index)
          }
          cachedPostDao.replaceFeed(feedKey, ownerDid, entities)
          feedCursorDao.setCursor(
            FeedCursorEntity(
              feedKey = feedKey,
              ownerDid = ownerDid,
              cursor = data.cursor,
              hasMore = data.cursor != null,
            )
          )
        } else {
          val currentCount = cachedPostDao.getPostCount(feedKey, ownerDid)
          val entities = domainPosts.mapIndexed { index, post ->
            post.toEntity(feedKey, ownerDid, currentCount + index)
          }
          cachedPostDao.insertPosts(entities)
          feedCursorDao.setCursor(
            FeedCursorEntity(
              feedKey = feedKey,
              ownerDid = ownerDid,
              cursor = data.cursor,
              hasMore = data.cursor != null,
            )
          )
        }
      } catch (e: Exception) {
        Timber.e(e, "Failed to persist timeline posts to cache")
      }

      // 4. Emit fresh network data
      emit(
        FeedState.Success(
          posts = domainPosts,
          cursor = data.cursor,
          hasMore = data.cursor != null,
        )
      )
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      Timber.e(e, "getTimeline failed")
      if (!cachedEmitted) {
        val cached = try {
          cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
        } catch (ex: Exception) {
          if (ex is CancellationException) throw ex
          emptyList()
        }
        if (cached.isNotEmpty()) {
          emit(
            FeedState.Success(
              posts = cached.map { it.toDomainModel() },
              cursor = null,
              hasMore = false,
            )
          )
        } else {
          emit(FeedState.Error(e.message ?: "Unknown error"))
        }
      }
    }
  }

  // ── Custom feed ───────────────────────────────────────────────────────

  override fun getCustomFeed(feedUri: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
    val ownerDid = currentUserDidOrNull() ?: "anonymous"
    val feedKey = "custom_$feedUri"
    val isInitialLoad = cursor == null
    var cachedEmitted = false

    if (isInitialLoad) {
      val cachedEntities = try {
        cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
      } catch (e: Exception) {
        Timber.w(e, "Failed to read cached posts for $feedKey")
        emptyList()
      }

      if (cachedEntities.isNotEmpty()) {
        val domainPosts = cachedEntities.map { it.toDomainModel() }
        val savedCursor = try {
          feedCursorDao.getCursor(feedKey, ownerDid)
        } catch (e: Exception) {
          null
        }
        emit(
          FeedState.Success(
            posts = domainPosts,
            cursor = savedCursor?.cursor,
            hasMore = savedCursor?.hasMore ?: true,
          )
        )
        cachedEmitted = true
      } else {
        emit(FeedState.Loading)
      }
    }

    try {
      // Saved feeds can be feed generators OR moderation/curation lists; lists
      // must go through app.bsky.feed.getListFeed (getFeed 400s on list URIs).
      val isList = feedUri.contains("/app.bsky.graph.list/")
      val (feed, feedCursor, responseCode) = if (isList) {
        val response = atProtoClient.app.bsky.feed.getListFeed(
          AppBskyFeedGetListFeedParameters(
            list = ATProtocolURI(feedUri),
            limit = limit,
            cursor = cursor,
          )
        )
        Triple(response.data?.feed, response.data?.cursor, response.responseCode)
      } else {
        val response = atProtoClient.app.bsky.feed.getFeed(
          AppBskyFeedGetFeedParameters(
            feed = ATProtocolURI(feedUri),
            limit = limit,
            cursor = cursor,
          )
        )
        Triple(response.data?.feed, response.data?.cursor, response.responseCode)
      }
      if (feed == null) {
        if (!cachedEmitted) {
          emit(FeedState.Error("Failed to load feed (code $responseCode)"))
        }
        return@flow
      }

      val domainPosts = mapFeedPage(feed)

      try {
        if (isInitialLoad) {
          val entities = domainPosts.mapIndexed { index, post ->
            post.toEntity(feedKey, ownerDid, index)
          }
          cachedPostDao.replaceFeed(feedKey, ownerDid, entities)
          feedCursorDao.setCursor(
            FeedCursorEntity(
              feedKey = feedKey,
              ownerDid = ownerDid,
              cursor = feedCursor,
              hasMore = feedCursor != null,
            )
          )
        } else {
          val currentCount = cachedPostDao.getPostCount(feedKey, ownerDid)
          val entities = domainPosts.mapIndexed { index, post ->
            post.toEntity(feedKey, ownerDid, currentCount + index)
          }
          cachedPostDao.insertPosts(entities)
          feedCursorDao.setCursor(
            FeedCursorEntity(
              feedKey = feedKey,
              ownerDid = ownerDid,
              cursor = feedCursor,
              hasMore = feedCursor != null,
            )
          )
        }
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Timber.e(e, "Failed to persist custom feed posts to cache")
      }

      emit(
        FeedState.Success(
          posts = domainPosts,
          cursor = feedCursor,
          hasMore = feedCursor != null,
        )
      )
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      Timber.e(e, "getCustomFeed failed")
      if (!cachedEmitted) {
        val cached = try {
          cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
        } catch (ex: Exception) {
          if (ex is CancellationException) throw ex
          emptyList()
        }
        if (cached.isNotEmpty()) {
          emit(
            FeedState.Success(
              posts = cached.map { it.toDomainModel() },
              cursor = null,
              hasMore = false,
            )
          )
        } else {
          emit(FeedState.Error(e.message ?: "Unknown error"))
        }
      }
    }
  }

  // ── Author feed ───────────────────────────────────────────────────────

  override fun getAuthorFeed(actor: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
    val ownerDid = currentUserDidOrNull() ?: "anonymous"
    val feedKey = "author_$actor"
    val isInitialLoad = cursor == null
    var cachedEmitted = false

    if (isInitialLoad) {
      val cachedEntities = try {
        cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Timber.w(e, "Failed to read cached posts for $feedKey")
        emptyList()
      }

      if (cachedEntities.isNotEmpty()) {
        val domainPosts = cachedEntities.map { it.toDomainModel() }
        val savedCursor = try {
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
          )
        )
        cachedEmitted = true
      } else {
        emit(FeedState.Loading)
      }
    }

    try {
      val response = atProtoClient.app.bsky.feed.getAuthorFeed(
        AppBskyFeedGetAuthorFeedParameters(
          actor = ATIdentifier.parse(actor),
          limit = limit,
          cursor = cursor,
        )
      )
      val data = response.data
      if (data == null) {
        if (!cachedEmitted) {
          emit(FeedState.Error("Failed to load author feed (code ${response.responseCode})"))
        }
        return@flow
      }

      val domainPosts = mapFeedPage(data.feed)

      try {
        if (isInitialLoad) {
          val entities = domainPosts.mapIndexed { index, post ->
            post.toEntity(feedKey, ownerDid, index)
          }
          cachedPostDao.replaceFeed(feedKey, ownerDid, entities)
          feedCursorDao.setCursor(
            FeedCursorEntity(
              feedKey = feedKey,
              ownerDid = ownerDid,
              cursor = data.cursor,
              hasMore = data.cursor != null,
            )
          )
        } else {
          val currentCount = cachedPostDao.getPostCount(feedKey, ownerDid)
          val entities = domainPosts.mapIndexed { index, post ->
            post.toEntity(feedKey, ownerDid, currentCount + index)
          }
          cachedPostDao.insertPosts(entities)
          feedCursorDao.setCursor(
            FeedCursorEntity(
              feedKey = feedKey,
              ownerDid = ownerDid,
              cursor = data.cursor,
              hasMore = data.cursor != null,
            )
          )
        }
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Timber.e(e, "Failed to persist author feed posts to cache")
      }

      emit(
        FeedState.Success(
          posts = domainPosts,
          cursor = data.cursor,
          hasMore = data.cursor != null,
        )
      )
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      Timber.e(e, "getAuthorFeed failed")
      if (!cachedEmitted) {
        val cached = try {
          cachedPostDao.getFeedPosts(feedKey, ownerDid, limit)
        } catch (ex: Exception) {
          if (ex is CancellationException) throw ex
          emptyList()
        }
        if (cached.isNotEmpty()) {
          emit(
            FeedState.Success(
              posts = cached.map { it.toDomainModel() },
              cursor = null,
              hasMore = false,
            )
          )
        } else {
          emit(FeedState.Error(e.message ?: "Unknown error"))
        }
      }
    }
  }

  // ── Saved feeds (feed picker) ──────────────────────────────────────────

  override suspend fun getSavedFeeds(): Result<List<SavedFeed>> = runCatching {
    val response = atProtoClient.app.bsky.actor.getPreferences(
      AppBskyActorGetPreferencesParameters()
    )
    val data = response.data
      ?: throw IllegalStateException("No data in getPreferences response (code ${response.responseCode})")

    // The "timeline" item is the built-in Following feed — the picker renders
    // it as a hardcoded row, so surfacing the raw pref item would show its
    // opaque TID as a feed name.
    val items = data.preferences
      .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.SavedFeedsPrefV2>()
      .flatMap { pref -> pref.value.items }
      .filter { it.type != "timeline" }

    // Hydrate feed generator metadata (displayName, avatar)
    val feedUris = items
      .filter { it.type == "feed" }
      .map { ATProtocolURI(it.value) }

    val generatorMap = if (feedUris.isNotEmpty()) {
      try {
        val genResponse = atProtoClient.app.bsky.feed.getFeedGenerators(
          AppBskyFeedGetFeedGeneratorsParameters(feeds = feedUris)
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
    val listMap = items
      .filter { it.type == "list" }
      .mapNotNull { item ->
        try {
          val listResponse = atProtoClient.app.bsky.graph.getList(
            AppBskyGraphGetListParameters(list = ATProtocolURI(item.value), limit = 1)
          )
          listResponse.data?.list?.let { item.value to it }
        } catch (e: Exception) {
          Timber.w(e, "Failed to hydrate list %s", item.value)
          null
        }
      }
      .toMap()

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

  override suspend fun likePost(uri: String, cid: String): Result<String> = runCatching {
    val repo = currentUserDid()
    val record = buildJsonObject {
      put("\$type", "app.bsky.feed.like")
      putJsonObject("subject") {
        put("uri", uri)
        put("cid", cid)
      }
      put("createdAt", nowIso8601())
    }
    val response = atProtoClient.com.atproto.repo.createRecord(
      ComAtprotoRepoCreateRecordInput(
        repo = ATIdentifier.parse(repo),
        collection = NSID("app.bsky.feed", "like"),
        record = record,
      )
    )
    val likeUri = response.data?.uri?.value ?: throw IllegalStateException("No URI in createRecord response")
    try {
      val existing = cachedPostDao.getPostByUri(uri, repo)
      if (existing != null) {
        cachedPostDao.updateLikeStatus(
          postUri = uri,
          ownerDid = repo,
          isLiked = true,
          likeCount = existing.likeCount + 1,
          likeUri = likeUri
        )
      }
    } catch (e: Exception) {
      Timber.w(e, "Failed to update like status in cache")
    }
    likeUri
  }.onFailure { Timber.e(it, "likePost failed") }

  override suspend fun unlikePost(likeUri: String): Result<Unit> = runCatching {
    deleteRecord(likeUri, "app.bsky.feed.like")
  }.onFailure { Timber.e(it, "unlikePost failed") }

  // ── Repost / Delete repost ────────────────────────────────────────────

  override suspend fun repost(uri: String, cid: String): Result<String> = runCatching {
    val repo = currentUserDid()
    val record = buildJsonObject {
      put("\$type", "app.bsky.feed.repost")
      putJsonObject("subject") {
        put("uri", uri)
        put("cid", cid)
      }
      put("createdAt", nowIso8601())
    }
    val response = atProtoClient.com.atproto.repo.createRecord(
      ComAtprotoRepoCreateRecordInput(
        repo = ATIdentifier.parse(repo),
        collection = NSID("app.bsky.feed", "repost"),
        record = record,
      )
    )
    val repostUri = response.data?.uri?.value ?: throw IllegalStateException("No URI in createRecord response")
    try {
      val existing = cachedPostDao.getPostByUri(uri, repo)
      if (existing != null) {
        cachedPostDao.updateRepostStatus(
          postUri = uri,
          ownerDid = repo,
          isReposted = true,
          repostCount = existing.repostCount + 1,
          repostUri = repostUri
        )
      }
    } catch (e: Exception) {
      Timber.w(e, "Failed to update repost status in cache")
    }
    repostUri
  }.onFailure { Timber.e(it, "repost failed") }

  override suspend fun deleteRepost(repostUri: String): Result<Unit> = runCatching {
    deleteRecord(repostUri, "app.bsky.feed.repost")
  }.onFailure { Timber.e(it, "deleteRepost failed") }

  // ── Delete post ───────────────────────────────────────────────────────

  override suspend fun deletePost(uri: String): Result<Unit> = runCatching {
    deleteRecord(uri, "app.bsky.feed.post")
  }.onFailure { Timber.e(it, "deletePost failed") }

  // ── Private helpers ───────────────────────────────────────────────────

  private suspend fun deleteRecord(recordUri: String, collection: String) {
    val atUri = ATProtocolURI(recordUri)
    val rkey = atUri.value.substringAfterLast("/")
    val repo = atUri.value.removePrefix("at://").substringBefore("/")
    atProtoClient.com.atproto.repo.deleteRecord(
      ComAtprotoRepoDeleteRecordInput(
        repo = ATIdentifier.parse(repo),
        collection = NSID.parse(collection),
        rkey = rkey,
      )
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

  private fun nowIso8601(): String {
    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
    sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
    return sdf.format(java.util.Date())
  }

  override suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView> = runCatching {
    val response = atProtoClient.app.bsky.feed.getFeedGenerator(
      AppBskyFeedGetFeedGeneratorParameters(feed = ATProtocolURI(feedUri))
    )
    response.data?.view
      ?: throw IllegalStateException("Failed to load feed generator (code ${response.responseCode})")
  }.onFailure { Timber.e(it, "getFeedGenerator failed") }

  override suspend fun getPopularFeedGenerators(limit: Int, cursor: String?): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>> = runCatching {
    val response = atProtoClient.app.bsky.unspecced.getPopularFeedGenerators(
      AppBskyUnspeccedGetPopularFeedGeneratorsParameters(limit = limit, cursor = cursor)
    )
    val data = response.data
      ?: throw IllegalStateException("Failed to get popular feed generators (code ${response.responseCode})")
    data.feeds to data.cursor
  }.onFailure { Timber.e(it, "getPopularFeedGenerators failed") }
}

// ==========================================================================
// Petrel → Domain mapping extensions
// ==========================================================================

internal fun AppBskyFeedDefsFeedViewPost.toDomainModel(): FeedPost? {
  return try {
    val pv = post
    val record = pv.record
    val text = record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""

    // Thread-context extraction (QA-3). Only hydrated PostView parents/roots can
    // be rendered as stacked slices; NotFound/Blocked unions fall back to SINGLE.
    val parentPv = (reply?.parent as? AppBskyFeedDefsReplyRefParentUnion.PostView)?.value
    val rootPv = (reply?.root as? AppBskyFeedDefsReplyRefRootUnion.PostView)?.value
    // The parent's own reply-parent URI decides whether the root→parent hop is
    // contiguous or truncated (mirrors iOS FeedTuner.isIncompleteThread).
    val parentReplyParentUri = parentPv?.record?.jsonObject
      ?.get("reply")?.jsonObject
      ?.get("parent")?.jsonObject
      ?.get("uri")?.jsonPrimitive?.contentOrNull

    val sliceKind = determineSliceKind(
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
      replyCount = pv.replyCount ?: 0,
      repostCount = pv.repostCount ?: 0,
      likeCount = pv.likeCount ?: 0,
      quoteCount = pv.quoteCount ?: 0,
      isLiked = pv.viewer?.like != null,
      isReposted = pv.viewer?.repost != null,
      isBookmarked = pv.viewer?.bookmarked == true,
      likeUri = pv.viewer?.like?.value,
      repostUri = pv.viewer?.repost?.value,
      embed = pv.embed?.toDomainModel(),
      labels = pv.labels?.map { it.`val` } ?: emptyList(),
      reason = reason?.toDomainModel(),
      reply = reply?.toDomainModel(),
      parentPost = if (sliceKind != ThreadSliceKind.SINGLE) parentPv?.toThreadContext() else null,
      rootPost = if (sliceKind == ThreadSliceKind.ROOT_PARENT_REPLY ||
        sliceKind == ThreadSliceKind.ROOT_TRUNCATED_PARENT_REPLY
      ) rootPv?.toThreadContext() else null,
      sliceKind = sliceKind,
    )
  } catch (e: Exception) {
    Timber.e(e, "Failed to map FeedViewPost")
    null
  }
}

/** Builds a lightweight thread-context copy from a hydrated PostView. */
internal fun AppBskyFeedDefsPostView.toThreadContext(): ThreadContextPost {
  val text = record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""
  return ThreadContextPost(
    uri = uri.value,
    cid = cid.value,
    author = author.toDomainModel(),
    text = text,
    indexedAt = indexedAt.value,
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

/**
 * Maps a feed page to domain posts, preserving feed order. Thread-context
 * dedupe is intentionally NOT applied here: it must run AFTER feed filtering
 * (in the ViewModel), otherwise a top-level post folded into a reply's slice
 * would be silently dropped when "hide replies" removes its host reply. See
 * [dedupeThreadSlices].
 */
internal fun mapFeedPage(feed: List<AppBskyFeedDefsFeedViewPost>): List<FeedPost> =
  feed.mapNotNull { it.toDomainModel() }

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

internal fun AppBskyActorDefsProfileViewBasic.toDomainModel(): FeedAuthor = FeedAuthor(
  did = did.toString(),
  handle = handle.toString(),
  displayName = displayName,
  avatarUrl = avatar?.toString(),
)

@Suppress("UNCHECKED_CAST")
internal fun AppBskyFeedDefsFeedViewPostReasonUnion.toDomainModel(): FeedReason? = when (this) {
  is AppBskyFeedDefsFeedViewPostReasonUnion.ReasonRepost -> {
    val reason = value as StandaloneReasonRepost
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
internal fun AppBskyFeedDefsPostViewEmbedUnion.toDomainModel(): FeedEmbed? = when (this) {
  is AppBskyFeedDefsPostViewEmbedUnion.View -> {
    val iv = value as StandaloneImagesView
    FeedEmbed.Images(
      images = iv.images.map { img ->
        FeedImage(
          thumb = img.thumb.toString(),
          fullsize = img.fullsize.toString(),
          alt = img.alt,
          aspectRatio = img.aspectRatio?.let { ar -> ar.width to ar.height },
        )
      }
    )
  }

  is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedExternalView -> {
    val ev = value as StandaloneExternalView
    FeedEmbed.External(
      link = ExternalLink(
        uri = ev.external.uri.toString(),
        title = ev.external.title,
        description = ev.external.description,
        thumb = ev.external.thumb?.toString(),
      )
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
    )
  }

  is AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedGalleryView ->
    FeedEmbed.Unknown("gallery")

  is AppBskyFeedDefsPostViewEmbedUnion.Unexpected ->
    FeedEmbed.Unknown("unexpected")
}

@Suppress("UNCHECKED_CAST")
private fun AppBskyEmbedRecordViewRecordUnion.toQuoteEmbed(): FeedEmbed? = when (this) {
  is AppBskyEmbedRecordViewRecordUnion.ViewRecord -> {
    val rec = value as StandaloneRecordViewRecord
    val text = rec.value.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""
    FeedEmbed.Record(
      post = QuotePost(
        uri = rec.uri.value,
        cid = rec.cid.value,
        author = rec.author.toDomainModel(),
        text = text,
        indexedAt = rec.indexedAt.value,
        embed = rec.embeds?.firstOrNull()?.toNestedEmbed(),
      )
    )
  }
  is AppBskyEmbedRecordViewRecordUnion.ViewNotFound -> {
    val nf = value as StandaloneRecordViewNotFound
    FeedEmbed.Record(
      post = QuotePost(
        uri = nf.uri.value, cid = "", author = FeedAuthor("", "", null, null),
        text = "", indexedAt = "", embed = null, isNotFound = true,
      )
    )
  }
  is AppBskyEmbedRecordViewRecordUnion.ViewBlocked -> {
    val bl = value as StandaloneRecordViewBlocked
    FeedEmbed.Record(
      post = QuotePost(
        uri = bl.uri.value, cid = "", author = FeedAuthor("", "", null, null),
        text = "", indexedAt = "", embed = null, isBlocked = true,
      )
    )
  }
  is AppBskyEmbedRecordViewRecordUnion.ViewDetached -> {
    val dt = value as StandaloneRecordViewDetached
    FeedEmbed.Record(
      post = QuotePost(
        uri = dt.uri.value, cid = "", author = FeedAuthor("", "", null, null),
        text = "", indexedAt = "", embed = null, isDetached = true,
      )
    )
  }
  // GeneratorView / ListView / LabelerView / StarterPack quote embeds are not
  // rendered as post quote cards yet — drop them so we don't show a broken card.
  else -> null
}

@Suppress("UNCHECKED_CAST")
private fun AppBskyEmbedRecordViewRecordEmbedsUnion.toNestedEmbed(): FeedEmbed? = when (this) {
  is AppBskyEmbedRecordViewRecordEmbedsUnion.View -> {
    val iv = value as StandaloneImagesView
    FeedEmbed.Images(
      images = iv.images.map { img ->
        FeedImage(
          thumb = img.thumb.toString(),
          fullsize = img.fullsize.toString(),
          alt = img.alt,
          aspectRatio = img.aspectRatio?.let { ar -> ar.width to ar.height },
        )
      }
    )
  }
  is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedExternalView -> {
    val ev = value as StandaloneExternalView
    FeedEmbed.External(
      link = ExternalLink(
        uri = ev.external.uri.toString(),
        title = ev.external.title,
        description = ev.external.description,
        thumb = ev.external.thumb?.toString(),
      )
    )
  }
  is AppBskyEmbedRecordViewRecordEmbedsUnion.AppBskyEmbedVideoView -> {
    val vv = value as StandaloneVideoView
    FeedEmbed.Video(
      thumbnail = vv.thumbnail?.toString(),
      playlist = vv.playlist.toString(),
      alt = vv.alt,
    )
  }
  else -> null
}

@Suppress("UNCHECKED_CAST")
private fun AppBskyEmbedRecordWithMediaViewMediaUnion.toMediaEmbed(): FeedEmbed? = when (this) {
  is AppBskyEmbedRecordWithMediaViewMediaUnion.View -> {
    val iv = value as StandaloneImagesView
    FeedEmbed.Images(
      images = iv.images.map { img ->
        FeedImage(
          thumb = img.thumb.toString(),
          fullsize = img.fullsize.toString(),
          alt = img.alt,
          aspectRatio = img.aspectRatio?.let { ar -> ar.width to ar.height },
        )
      }
    )
  }
  is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedExternalView -> {
    val ev = value as StandaloneExternalView
    FeedEmbed.External(
      link = ExternalLink(
        uri = ev.external.uri.toString(),
        title = ev.external.title,
        description = ev.external.description,
        thumb = ev.external.thumb?.toString(),
      )
    )
  }
  is AppBskyEmbedRecordWithMediaViewMediaUnion.AppBskyEmbedVideoView -> {
    val vv = value as StandaloneVideoView
    FeedEmbed.Video(
      thumbnail = vv.thumbnail?.toString(),
      playlist = vv.playlist.toString(),
      alt = vv.alt,
    )
  }
  else -> null
}
