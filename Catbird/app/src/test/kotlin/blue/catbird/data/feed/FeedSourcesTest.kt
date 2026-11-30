package blue.catbird.data.feed

import blue.catbird.util.recordFixtureCid
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.feed.AuthorFilter
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.generated.getActorLikes
import blue.catbird.petrel.generated.getAuthorFeed
import blue.catbird.petrel.generated.getFeed
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsFeedViewPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedGetActorLikesOutput
import blue.catbird.petrel.generated.AppBskyFeedGetAuthorFeedOutput
import blue.catbird.petrel.generated.AppBskyFeedGetFeedOutput
import blue.catbird.petrel.generated.AppBskyFeedGetTimelineOutput
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class FeedSourcesTest {

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
    private val settingsRepo = mockk<SettingsRepository>(relaxed = true)

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetFeedKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetAuthorFeedKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetActorLikesKt")
    }

    private fun mockPostView(uri: String) = AppBskyFeedDefsPostView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(uri)),
        author = AppBskyActorDefsProfileViewBasic(
            did = DID.parse("did:plc:alice"),
            handle = Handle("alice.bsky.social"),
            displayName = "Alice",
            avatar = null,
        ),
        record = buildJsonObject { put("text", "Post $uri") },
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    private fun mockFeedViewPost(uri: String) = AppBskyFeedDefsFeedViewPost(
        post = mockPostView(uri),
    )

    @Test
    fun `home fallback appends marker and switches to discover`() = runTest {
        val followingSource = mockk<FeedSource>()
        val discoverSource = mockk<FeedSource>()

        coEvery { followingSource.fetch(cursor = null, limit = 30) } returns
            FeedFetchResult(posts = listOf(fPost("at://did:plc:p/app.bsky.feed.post/1")), cursor = null)
        coEvery { discoverSource.fetch(cursor = null, limit = 30) } returns
            FeedFetchResult(posts = listOf(fPost("at://did:plc:d/app.bsky.feed.post/1")), cursor = "c2")

        val homeFallback = HomeFallbackFeedSource(followingSource, discoverSource)
        val page = homeFallback.fetch(cursor = null, limit = 30)

        assertEquals(listOf("at://did:plc:p/app.bsky.feed.post/1", "fallback-marker-post", "at://did:plc:d/app.bsky.feed.post/1"), page.posts.map { it.uri })
        assertEquals("c2", page.cursor)

        // Second fetch delegates directly to discover
        coEvery { discoverSource.fetch(cursor = "c2", limit = 30) } returns
            FeedFetchResult(posts = listOf(fPost("at://did:plc:d/app.bsky.feed.post/2")), cursor = "c3")

        val page2 = homeFallback.fetch(cursor = "c2", limit = 30)
        assertEquals(listOf("at://did:plc:d/app.bsky.feed.post/2"), page2.posts.map { it.uri })
        assertEquals("c3", page2.cursor)
    }

    @Test
    fun `custom feed truncates over-returned posts and drops cursor on empty result`() = runTest {
        val feedUri = "at://did:plc:feed/app.bsky.feed.generator/test"
        val customSource = CustomFeedSource(
            descriptor = FeedDescriptor.Feedgen(feedUri),
            client = client,
            settingsRepository = settingsRepo,
            preferencesRepository = prefsRepo,
        )

        // Return 5 posts when limit is 3
        val posts = (1..5).map { mockFeedViewPost("at://did:plc:p/app.bsky.feed.post/$it") }
        coEvery { client.app.bsky.feed.getFeed(any()) } returns
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyFeedGetFeedOutput(feed = posts, cursor = "next-cursor"),
            )

        val result = customSource.fetch(cursor = null, limit = 3)
        assertEquals(3, result.posts.size)
        assertEquals("next-cursor", result.cursor)

        // Empty posts drops cursor
        coEvery { client.app.bsky.feed.getFeed(any()) } returns
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyFeedGetFeedOutput(feed = emptyList(), cursor = "empty-cursor"),
            )

        val emptyResult = customSource.fetch(cursor = null, limit = 3)
        assertEquals(0, emptyResult.posts.size)
        assertNull(emptyResult.cursor)
    }

    @Test
    fun `author feed passes correct wire filter`() = runTest {
        val authorSource = AuthorFeedSource(
            descriptor = FeedDescriptor.Author("did:plc:alice", AuthorFilter.POSTS_WITH_VIDEO),
            client = client,
        )

        coEvery { client.app.bsky.feed.getAuthorFeed(match { it.filter == "posts_with_video" }) } returns
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyFeedGetAuthorFeedOutput(feed = listOf(mockFeedViewPost("at://did:plc:v/app.bsky.feed.post/1")), cursor = "c_author"),
            )

        val result = authorSource.fetch(cursor = null, limit = 30)
        assertEquals(listOf("at://did:plc:v/app.bsky.feed.post/1"), result.posts.map { it.uri })
        assertEquals("c_author", result.cursor)
    }

    @Test
    fun `likes source returns mapped feed posts`() = runTest {
        val likesSource = LikesFeedSource(
            descriptor = FeedDescriptor.Likes("did:plc:alice"),
            client = client,
        )

        coEvery { client.app.bsky.feed.getActorLikes(any()) } returns
            ATProtoResponse(
                responseCode = 200,
                data = AppBskyFeedGetActorLikesOutput(feed = listOf(mockFeedViewPost("at://did:plc:l/app.bsky.feed.post/1")), cursor = "c_likes"),
            )

        val result = likesSource.fetch(cursor = null, limit = 30)
        assertEquals(listOf("at://did:plc:l/app.bsky.feed.post/1"), result.posts.map { it.uri })
        assertEquals("c_likes", result.cursor)
    }

    private fun fPost(uri: String) = FeedPost(
        uri = uri,
        cid = recordFixtureCid(uri),
        author = FeedAuthor("did:alice", "alice", "Alice", null),
        text = "Post $uri",
        indexedAt = "2026-08-24T12:00:00Z",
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
}
