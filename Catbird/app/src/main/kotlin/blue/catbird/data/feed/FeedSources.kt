package blue.catbird.data.feed

import blue.catbird.domain.model.toDisplayCount
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.toDomainModel
import blue.catbird.domain.model.toDomainModel
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsFeedViewPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetActorLikesParameters
import blue.catbird.petrel.generated.AppBskyFeedGetAuthorFeedParameters
import blue.catbird.petrel.generated.AppBskyFeedGetFeedParameters
import blue.catbird.petrel.generated.AppBskyFeedGetListFeedParameters
import blue.catbird.petrel.generated.AppBskyFeedGetPostsParameters
import blue.catbird.petrel.generated.AppBskyFeedGetTimelineParameters
import blue.catbird.petrel.generated.getActorLikes
import blue.catbird.petrel.generated.getAuthorFeed
import blue.catbird.petrel.generated.getFeed
import blue.catbird.petrel.generated.getListFeed
import blue.catbird.petrel.generated.getPosts
import blue.catbird.petrel.generated.getTimeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

class FollowingFeedSource(
    private val client: ATProtoClient,
) : FeedSource {
    override val descriptor: FeedDescriptor = FeedDescriptor.Following

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        val response = client.app.bsky.feed.getTimeline(
            AppBskyFeedGetTimelineParameters(cursor = cursor, limit = limit)
        )
        val data = response.data
            ?: throw IllegalStateException("Failed to load timeline (code ${response.responseCode})")
        val posts = withContext(Dispatchers.Default) {
            data.feed.mapNotNull { it.toDomainModel() }
        }
        return FeedFetchResult(posts = posts, cursor = data.cursor)
    }

    override suspend fun peekLatest(): FeedPost? {
        val result = fetch(cursor = null, limit = 1)
        return result.posts.firstOrNull()
    }
}

class CustomFeedSource(
    override val descriptor: FeedDescriptor.Feedgen,
    private val client: ATProtoClient,
    private val settingsRepository: SettingsRepository,
    private val preferencesRepository: PreferencesRepository,
) : FeedSource {

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        val response = client.app.bsky.feed.getFeed(
            AppBskyFeedGetFeedParameters(
                feed = ATProtocolURI(descriptor.uri),
                cursor = cursor,
                limit = limit,
            )
        )
        val data = response.data
            ?: throw IllegalStateException("Failed to load custom feed ${descriptor.uri} (code ${response.responseCode})")
        val truncatedPosts = withContext(Dispatchers.Default) {
            val posts = data.feed.mapNotNull { it.toDomainModel() }
            // Custom feeds may over-return: truncate client-side to limit
            if (posts.size > limit) posts.take(limit) else posts
        }
        // Cursor is dropped when a page returns empty
        val nextCursor = if (truncatedPosts.isEmpty()) null else data.cursor

        return FeedFetchResult(posts = truncatedPosts, cursor = nextCursor)
    }

    override suspend fun peekLatest(): FeedPost? {
        val result = fetch(cursor = null, limit = 1)
        return result.posts.firstOrNull()
    }
}

class ListFeedSource(
    override val descriptor: FeedDescriptor.ListFeed,
    private val client: ATProtoClient,
) : FeedSource {

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        val response = client.app.bsky.feed.getListFeed(
            AppBskyFeedGetListFeedParameters(
                list = ATProtocolURI(descriptor.uri),
                cursor = cursor,
                limit = limit,
            )
        )
        val data = response.data
            ?: throw IllegalStateException("Failed to load list feed ${descriptor.uri} (code ${response.responseCode})")
        val posts = withContext(Dispatchers.Default) {
            data.feed.mapNotNull { it.toDomainModel() }
        }
        val nextCursor = if (posts.isEmpty()) null else data.cursor
        return FeedFetchResult(posts = posts, cursor = nextCursor)
    }

    override suspend fun peekLatest(): FeedPost? {
        val result = fetch(cursor = null, limit = 1)
        return result.posts.firstOrNull()
    }
}

class AuthorFeedSource(
    override val descriptor: FeedDescriptor.Author,
    private val client: ATProtoClient,
) : FeedSource {

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        val response = client.app.bsky.feed.getAuthorFeed(
            AppBskyFeedGetAuthorFeedParameters(
                actor = ATIdentifier.parse(descriptor.did),
                filter = descriptor.filter.wire,
                cursor = cursor,
                limit = limit,
            )
        )
        val data = response.data
            ?: throw IllegalStateException("Failed to load author feed ${descriptor.did} (code ${response.responseCode})")
        val posts = withContext(Dispatchers.Default) {
            data.feed.mapNotNull { it.toDomainModel() }
        }
        val nextCursor = if (posts.isEmpty()) null else data.cursor
        return FeedFetchResult(posts = posts, cursor = nextCursor)
    }

    override suspend fun peekLatest(): FeedPost? {
        val result = fetch(cursor = null, limit = 1)
        return result.posts.firstOrNull()
    }
}

class LikesFeedSource(
    override val descriptor: FeedDescriptor.Likes,
    private val client: ATProtoClient,
) : FeedSource {

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        val response = client.app.bsky.feed.getActorLikes(
            AppBskyFeedGetActorLikesParameters(
                actor = ATIdentifier.parse(descriptor.did),
                cursor = cursor,
                limit = limit,
            )
        )
        val data = response.data
            ?: throw IllegalStateException("Failed to load likes for ${descriptor.did} (code ${response.responseCode})")
        val posts = withContext(Dispatchers.Default) {
            data.feed.mapNotNull { it.toDomainModel() }
        }
        val nextCursor = if (posts.isEmpty()) null else data.cursor
        return FeedFetchResult(posts = posts, cursor = nextCursor)
    }

    override suspend fun peekLatest(): FeedPost? {
        val result = fetch(cursor = null, limit = 1)
        return result.posts.firstOrNull()
    }
}

class PostListFeedSource(
    override val descriptor: FeedDescriptor.PostList,
    private val client: ATProtoClient,
) : FeedSource {

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        val response = client.app.bsky.feed.getPosts(
            AppBskyFeedGetPostsParameters(
                uris = descriptor.uris.map { ATProtocolURI(it) }
            )
        )
        val data = response.data
            ?: throw IllegalStateException("Failed to load posts (code ${response.responseCode})")
        val posts = withContext(Dispatchers.Default) {
            data.posts.mapNotNull { it.toFeedPost() }
        }
        return FeedFetchResult(posts = posts, cursor = null)
    }

    override suspend fun peekLatest(): FeedPost? = null
}

class HomeFallbackFeedSource(
    private val followingSource: FeedSource,
    private val discoverSource: FeedSource,
) : FeedSource {

    override val descriptor: FeedDescriptor = FeedDescriptor.Following
    private var isFallingBack: Boolean = false

    override suspend fun fetch(cursor: String?, limit: Int): FeedFetchResult {
        if (cursor == null) {
            isFallingBack = false
        }

        if (!isFallingBack) {
            val timelineResult = followingSource.fetch(cursor = cursor, limit = limit)
            if (timelineResult.cursor == null) {
                // Following exhausted -> switch to Discover
                isFallingBack = true
                val discoverResult = try {
                    discoverSource.fetch(cursor = null, limit = limit)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to load Discover fallback")
                    FeedFetchResult(posts = emptyList(), cursor = null)
                }
                val markerPost = FeedPost(
                    uri = "fallback-marker-post",
                    cid = "",
                    author = FeedAuthor("did:catbird:system", "system", "Discover", null),
                    text = "We ran out of posts from your follows. Here's the latest from Discover.",
                    indexedAt = "",
                    replyCount = 0,
                    repostCount = 0,
                    likeCount = 0,
                    quoteCount = 0,
                    isLiked = false,
                    isReposted = false,
                    isBookmarked = false,
                    likeUri = null,
                    repostUri = null,
                    embed = null,
                    labels = emptyList(),
                    reason = null,
                    reply = null,
                )
                val combinedPosts = timelineResult.posts + listOf(markerPost) + discoverResult.posts
                return FeedFetchResult(posts = combinedPosts, cursor = discoverResult.cursor)
            }
            return timelineResult
        } else {
            return discoverSource.fetch(cursor = cursor, limit = limit)
        }
    }

    override suspend fun peekLatest(): FeedPost? {
        return if (isFallingBack) {
            discoverSource.peekLatest()
        } else {
            followingSource.peekLatest()
        }
    }
}

@Singleton
class FeedSourceFactory @Inject constructor(
    private val client: ATProtoClient,
    private val preferencesRepository: PreferencesRepository,
    private val settingsRepository: SettingsRepository,
) {
    fun create(descriptor: FeedDescriptor, followingFallbackToDiscover: Boolean = false): FeedSource {
        return when (descriptor) {
            is FeedDescriptor.Following -> {
                val following = FollowingFeedSource(client)
                if (followingFallbackToDiscover) {
                    val discover = CustomFeedSource(
                        descriptor = FeedDescriptor.Feedgen(FeedConstants.DISCOVER_FEED_URI),
                        client = client,
                        settingsRepository = settingsRepository,
                        preferencesRepository = preferencesRepository,
                    )
                    HomeFallbackFeedSource(following, discover)
                } else {
                    following
                }
            }
            is FeedDescriptor.Feedgen -> CustomFeedSource(
                descriptor = descriptor,
                client = client,
                settingsRepository = settingsRepository,
                preferencesRepository = preferencesRepository,
            )
            is FeedDescriptor.ListFeed -> ListFeedSource(descriptor, client)
            is FeedDescriptor.Author -> AuthorFeedSource(descriptor, client)
            is FeedDescriptor.Likes -> LikesFeedSource(descriptor, client)
            is FeedDescriptor.PostList -> PostListFeedSource(descriptor, client)
        }
    }
}

private fun AppBskyFeedDefsPostView.toFeedPost(): FeedPost? {
    return try {
        val text = record.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""
        FeedPost(
            uri = uri.value,
            cid = cid.value,
            author = author.toDomainModel(),
            text = text,
            indexedAt = indexedAt.value,
            replyCount = replyCount?.toDisplayCount() ?: 0,
            repostCount = repostCount?.toDisplayCount() ?: 0,
            likeCount = likeCount?.toDisplayCount() ?: 0,
            quoteCount = quoteCount?.toDisplayCount() ?: 0,
            isLiked = viewer?.like != null,
            isReposted = viewer?.repost != null,
            isBookmarked = viewer?.bookmarked == true,
            likeUri = viewer?.like?.value,
            repostUri = viewer?.repost?.value,
            embed = embed?.toDomainModel(),
            labels = labels?.map { it.toDomainModel() } ?: emptyList(),
            reason = null,
            reply = null,
        )
    } catch (e: Exception) {
        null
    }
}
