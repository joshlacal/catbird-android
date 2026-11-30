package blue.catbird.data.repository

import blue.catbird.util.recordFixtureCid
import android.content.Context
import android.os.Build
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.generated.AppBskyBookmarkGetBookmarksOutput
import blue.catbird.petrel.generated.createBookmark
import blue.catbird.petrel.generated.deleteBookmark
import blue.catbird.petrel.generated.getBookmarks
import blue.catbird.services.feed.PostShadowManager
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class BookmarkRepositoryTest {

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val shadow = PostShadowManager()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var repository: BookmarkRepositoryImpl
    private lateinit var context: Context

    private fun testPost(uri: String, cid: String = recordFixtureCid(uri), isBookmarked: Boolean = false) = FeedPost(
        uri = uri,
        cid = cid,
        author = FeedAuthor("did:plc:alice", "alice.bsky.social", "Alice", null),
        text = "Hello",
        indexedAt = "2026-08-24T00:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 0,
        quoteCount = 0,
        isLiked = false,
        isReposted = false,
        isBookmarked = isBookmarked,
        likeUri = null,
        repostUri = null,
        embed = null,
        labels = emptyList(),
        reason = null,
        reply = null,
    )

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyBookmarkCreateBookmarkKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyBookmarkDeleteBookmarkKt")
        mockkStatic("blue.catbird.petrel.generated.AppBskyBookmarkGetBookmarksKt")
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("catbird_bookmarks", Context.MODE_PRIVATE).edit().clear().commit()
        repository = BookmarkRepositoryImpl(context, client, shadow, json)
    }

    @Test
    fun testToggleCreateBookmark() = runBlocking {
        coEvery { client.app.bsky.bookmark.createBookmark(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = Unit,
        )

        val post = testPost("at://did:plc:alice/app.bsky.feed.post/1", isBookmarked = false)
        val result = repository.toggle(post)
        assertTrue(result.isSuccess)
        assertEquals(BookmarkAction.CREATED, result.getOrThrow())
        assertEquals(true, shadow.shadow("at://did:plc:alice/app.bsky.feed.post/1")?.bookmarked)
    }

    @Test
    fun testToggleDeleteBookmark() = runBlocking {
        coEvery { client.app.bsky.bookmark.deleteBookmark(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = Unit,
        )

        val post = testPost("at://did:plc:alice/app.bsky.feed.post/1", isBookmarked = true)
        val result = repository.toggle(post)
        assertTrue(result.isSuccess)
        assertEquals(BookmarkAction.DELETED, result.getOrThrow())
        assertEquals(false, shadow.shadow("at://did:plc:alice/app.bsky.feed.post/1")?.bookmarked)
    }

    @Test
    fun testGetBookmarks() = runBlocking {
        coEvery { client.app.bsky.bookmark.getBookmarks(any()) } returns ATProtoResponse(
            responseCode = 200,
            data = AppBskyBookmarkGetBookmarksOutput(
                bookmarks = emptyList(),
                cursor = "cursor1"
            ),
        )

        val result = repository.getBookmarks()
        assertTrue(result.isSuccess)
        assertEquals("cursor1", result.getOrThrow().cursor)
    }
}
