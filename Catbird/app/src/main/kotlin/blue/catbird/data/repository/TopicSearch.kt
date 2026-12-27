package blue.catbird.data.repository

import blue.catbird.domain.model.PostSearchPage
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.toQueryItems
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Defs
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Output
import blue.catbird.petrel.generated.AppBskyFeedSearchPostsV2Parameters
import blue.catbird.petrel.generated.searchPostsV2
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class TopicSearchMode { DECLARED, KEYWORD }

data class TopicPostPage(
    val page: PostSearchPage,
    val mode: TopicSearchMode,
)

internal suspend fun ATProtoClient.topicPosts(
    topic: String,
    sort: String,
    cursor: String?,
    mode: TopicSearchMode,
): Pair<AppBskyFeedSearchPostsV2Output, TopicSearchMode> {
    require(topic.isNotBlank())
    currentCoroutineContext().ensureActive()
    val params = AppBskyFeedSearchPostsV2Parameters(cursor = cursor, limit = 25, sort = sort)
    if (mode == TopicSearchMode.DECLARED) {
        val result = declaredPosts(topic, params).checkedData()
        currentCoroutineContext().ensureActive()
        // Only a genuinely empty first page permits broadening. Decide before mapping or moderation.
        val empty = result.posts.isEmpty() && result.cursor == null && (result.hitsTotal ?: 0L) == 0L
        if (cursor != null || !empty) {
            val matching =
                result.posts.filter {
                    val declared = (it.record as? JsonObject)?.get("topic") as? JsonObject
                    val value = declared?.get("value") as? JsonPrimitive
                    value != null && value.isString && value.content.equals(topic, ignoreCase = true)
                }
            // Older services may silently ignore unknown filters and return unrelated posts.
            check(result.posts.isEmpty() || matching.isNotEmpty()) { "Topic filter was not honored" }
            return result.copy(posts = matching) to TopicSearchMode.DECLARED
        }
    }
    // A topic is a literal, even when it looks like a search operator.
    val result =
        app.bsky.feed
            .searchPostsV2(params.copy(query = topic))
            .checkedData()
    currentCoroutineContext().ensureActive()
    return result to TopicSearchMode.KEYWORD
}

private fun ATProtoResponse<AppBskyFeedSearchPostsV2Output>.checkedData(): AppBskyFeedSearchPostsV2Output =
    checkNotNull(data?.takeIf { responseCode == 200 }) { "searchPostsV2 failed (code $responseCode)" }

// Remove when the Petrel pin advances from 75784f9d to a revision with the generated topics parameter (7f67d03d).
private suspend fun ATProtoClient.declaredPosts(
    topic: String,
    params: AppBskyFeedSearchPostsV2Parameters,
): ATProtoResponse<AppBskyFeedSearchPostsV2Output> =
    networkService.performRequest(
        method = "GET",
        endpoint = AppBskyFeedSearchPostsV2Defs.TYPE_IDENTIFIER,
        queryItems = params.toQueryItems() + ("topics" to topic),
        headers = mapOf("Accept" to "application/json"),
        body = null,
    )
