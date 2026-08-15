package blue.catbird.data.repository

import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.SearchResults
import blue.catbird.feature.search.TrendingTopic
import blue.catbird.petrel.client.ATProtoClient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight profile returned by typeahead (basic fields only).
 */
data class TypeaheadProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

interface SearchRepository {
    suspend fun searchActorsTypeahead(query: String, limit: Int = 8): Result<List<TypeaheadProfile>>
    suspend fun searchActors(query: String, cursor: String? = null): Result<SearchResults<ProfileView>>
    suspend fun searchPosts(query: String, cursor: String? = null, sort: String? = null): Result<SearchResults<FeedPost>>
    suspend fun getSuggestions(cursor: String? = null): Result<List<ProfileView>>
    suspend fun getSuggestedFeeds(cursor: String? = null): Result<SearchResults<FeedGenerator>>
    suspend fun getTrendingTopics(limit: Int = 10): Result<List<TrendingTopic>>
}

@Singleton
class SearchRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient,
) : SearchRepository {

    // -- Typeahead (prefix search for auto-complete) ----------------------

    override suspend fun searchActorsTypeahead(
        query: String,
        limit: Int,
    ): Result<List<TypeaheadProfile>> = runCatching {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@runCatching emptyList()

        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.actor.searchActorsTypeahead",
            queryParams = mapOf(
                "q" to trimmed,
                "limit" to limit.coerceIn(1, 25).toString(),
            ),
            headers = mapOf("Accept" to "application/json"),
        )
        requireSuccess(response.responseCode, "searchActorsTypeahead")
        response.data?.jsonObject
            ?.get("actors")?.jsonArray.orEmpty()
            .mapNotNull { it.jsonObject.toTypeaheadProfile() }
    }

    // -- Full actor search ------------------------------------------------

    override suspend fun searchActors(
        query: String,
        cursor: String?,
    ): Result<SearchResults<ProfileView>> = runCatching {
        val params = buildMap {
            put("q", query.trim())
            put("limit", "25")
            if (cursor != null) put("cursor", cursor)
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.actor.searchActors",
            queryParams = params,
            headers = mapOf("Accept" to "application/json"),
        )
        requireSuccess(response.responseCode, "searchActors")
        val json = response.data?.jsonObject ?: error("searchActors returned null body")
        val pageCursor = json.stringOrNull("cursor")
        val actors = json["actors"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonObject.toProfileView() }
        SearchResults(items = actors, cursor = pageCursor, hasMore = pageCursor != null)
    }

    // -- Post search ------------------------------------------------------

    override suspend fun searchPosts(
        query: String,
        cursor: String?,
        sort: String?,
    ): Result<SearchResults<FeedPost>> = runCatching {
        val params = buildMap {
            put("q", query.trim())
            put("limit", "25")
            if (cursor != null) put("cursor", cursor)
            if (sort != null) put("sort", sort)
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.feed.searchPosts",
            queryParams = params,
            headers = mapOf("Accept" to "application/json"),
        )
        requireSuccess(response.responseCode, "searchPosts")
        val json = response.data?.jsonObject ?: error("searchPosts returned null body")
        val pageCursor = json.stringOrNull("cursor")
        val posts = json["posts"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonObject.toFeedPostDirect() }
        SearchResults(items = posts, cursor = pageCursor, hasMore = pageCursor != null)
    }

    // -- Suggested follows ------------------------------------------------

    override suspend fun getSuggestions(cursor: String?): Result<List<ProfileView>> = runCatching {
        val params = buildMap {
            put("limit", "20")
            if (cursor != null) put("cursor", cursor)
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.actor.getSuggestions",
            queryParams = params,
            headers = mapOf("Accept" to "application/json"),
        )
        requireSuccess(response.responseCode, "getSuggestions")
        response.data?.jsonObject
            ?.get("actors")?.jsonArray.orEmpty()
            .mapNotNull { it.jsonObject.toProfileView() }
    }

    // -- Suggested feeds --------------------------------------------------

    override suspend fun getSuggestedFeeds(
        cursor: String?,
    ): Result<SearchResults<FeedGenerator>> = runCatching {
        val params = buildMap {
            put("limit", "20")
            if (cursor != null) put("cursor", cursor)
        }
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.feed.getSuggestedFeeds",
            queryParams = params,
            headers = mapOf("Accept" to "application/json"),
        )
        requireSuccess(response.responseCode, "getSuggestedFeeds")
        val json = response.data?.jsonObject ?: error("getSuggestedFeeds returned null body")
        val pageCursor = json.stringOrNull("cursor")
        val feeds = json["feeds"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonObject.toFeedGenerator() }
        SearchResults(items = feeds, cursor = pageCursor, hasMore = pageCursor != null)
    }

    // -- Trending topics --------------------------------------------------

    override suspend fun getTrendingTopics(limit: Int): Result<List<TrendingTopic>> = runCatching {
        val response = atProtoClient.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "app.bsky.unspecced.getTrends",
            queryParams = mapOf("limit" to limit.toString()),
            headers = mapOf("Accept" to "application/json"),
        )
        requireSuccess(response.responseCode, "getTrends")
        response.data?.jsonObject
            ?.get("trends")?.jsonArray.orEmpty()
            .mapNotNull { element ->
                val obj = element.jsonObject
                val topic = obj.stringOrNull("topic") ?: return@mapNotNull null
                val displayName = obj.stringOrNull("displayName") ?: topic
                TrendingTopic(
                    topic = topic,
                    displayName = displayName,
                    postCount = obj.intOrNull("postCount") ?: 0,
                    category = obj.stringOrNull("category"),
                )
            }
    }

    // ── JSON mapping helpers ─────────────────────────────────────────────

    private fun JsonObject.toTypeaheadProfile(): TypeaheadProfile? {
        val did = stringOrNull("did") ?: return null
        val handle = stringOrNull("handle") ?: return null
        return TypeaheadProfile(
            did = did,
            handle = handle,
            displayName = stringOrNull("displayName"),
            avatarUrl = stringOrNull("avatar"),
        )
    }

    private fun JsonObject.toProfileView(): ProfileView {
        val viewer = this["viewer"]?.jsonObject
        return ProfileView(
            did = stringOrNull("did") ?: "",
            handle = stringOrNull("handle") ?: "",
            displayName = stringOrNull("displayName"),
            avatarUrl = stringOrNull("avatar"),
            description = stringOrNull("description"),
            isFollowing = viewer?.stringOrNull("following") != null,
            followUri = viewer?.stringOrNull("following"),
            isFollowedBy = viewer?.stringOrNull("followedBy") != null,
        )
    }

    /**
     * Maps a PostView directly (not wrapped in a feed item envelope).
     * The searchPosts endpoint returns PostView objects directly.
     */
    private fun JsonObject.toFeedPostDirect(): FeedPost? {
        val author = this["author"]?.jsonObject ?: return null
        val record = this["record"]?.jsonObject
        val viewer = this["viewer"]?.jsonObject

        return FeedPost(
            uri = stringOrNull("uri") ?: return null,
            cid = stringOrNull("cid") ?: return null,
            author = FeedAuthor(
                did = author.stringOrNull("did") ?: "",
                handle = author.stringOrNull("handle") ?: "",
                displayName = author.stringOrNull("displayName"),
                avatarUrl = author.stringOrNull("avatar"),
            ),
            text = record?.stringOrNull("text") ?: "",
            indexedAt = stringOrNull("indexedAt") ?: "",
            replyCount = intOrNull("replyCount") ?: 0,
            repostCount = intOrNull("repostCount") ?: 0,
            likeCount = intOrNull("likeCount") ?: 0,
            quoteCount = intOrNull("quoteCount") ?: 0,
            isLiked = viewer?.stringOrNull("like") != null,
            isReposted = viewer?.stringOrNull("repost") != null,
            isBookmarked = false,
            likeUri = viewer?.stringOrNull("like"),
            repostUri = viewer?.stringOrNull("repost"),
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null,
        )
    }

    private fun JsonObject.toFeedGenerator(): FeedGenerator? {
        val creator = this["creator"]?.jsonObject?.toProfileView() ?: return null
        return FeedGenerator(
            uri = stringOrNull("uri") ?: return null,
            cid = stringOrNull("cid") ?: return null,
            did = stringOrNull("did") ?: creator.did,
            creator = creator,
            displayName = stringOrNull("displayName") ?: "",
            description = stringOrNull("description"),
            avatarUrl = stringOrNull("avatar"),
            likeCount = intOrNull("likeCount") ?: 0,
            isOnline = this["viewer"]?.jsonObject
                ?.get("like")?.jsonPrimitive?.contentOrNull != null || true,
            isValid = true,
        )
    }

    private fun requireSuccess(code: Int, label: String) {
        if (code !in 200..299) {
            throw IllegalStateException("$label failed with HTTP $code")
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.intOrNull(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull
}
