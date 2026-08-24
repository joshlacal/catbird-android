package blue.catbird.feature.bookmarks

import blue.catbird.data.repository.BookmarkAction
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.BookmarksPage
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkView
import blue.catbird.petrel.generated.ComAtprotoRepoStrongRef
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkViewItemUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val bookmarkRepository: BookmarkRepository = mockk(relaxed = true)
    private val postInteractionRepository: PostInteractionRepository = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val postShadowManager = PostShadowManager()

    private val postUri = "at://did:plc:test/app.bsky.feed.post/1"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun makePostView(
        uri: String = postUri,
        text: String? = "Test post",
    ): AppBskyFeedDefsPostView {
        val record = if (text != null) {
            JsonObject(mapOf("text" to JsonPrimitive(text)))
        } else {
            JsonObject(emptyMap())
        }

        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID("bafytest"),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:test"),
                handle = Handle("test.bsky.social"),
                displayName = "Test User",
            ),
            record = record,
            replyCount = 0,
            repostCount = 0,
            likeCount = 5,
            quoteCount = 0,
            indexedAt = ATProtocolDate("2024-01-01T00:00:00Z"),
            viewer = AppBskyFeedDefsViewerState(
                repost = null,
                like = null,
                bookmarked = null,
            ),
        )
    }

    @Test
    fun `loads bookmarks on init and maps to posts`() = runTest {
        val postView = makePostView(postUri)
        val bookmarkView = AppBskyBookmarkDefsBookmarkView(
            subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID("bafytest")),
            item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(postView)
        )
        coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns Result.success(
            BookmarksPage(items = listOf(bookmarkView), cursor = "cursor1")
        )
        coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)

        val viewModel = BookmarksViewModel(
            bookmarkRepository = bookmarkRepository,
            postInteractionRepository = postInteractionRepository,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager
        )
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.posts.size)
        assertEquals(postUri, viewModel.uiState.value.posts[0].uri)
        assertEquals("cursor1", viewModel.uiState.value.cursor)
    }

    @Test
    fun `toggleLike in BookmarksViewModel calls postInteractionRepository`() = runTest {
        val postView = makePostView(postUri)
        val bookmarkView = AppBskyBookmarkDefsBookmarkView(
            subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID("bafytest")),
            item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(postView)
        )
        coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns Result.success(
            BookmarksPage(items = listOf(bookmarkView), cursor = null)
        )
        coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)

        val viewModel = BookmarksViewModel(
            bookmarkRepository = bookmarkRepository,
            postInteractionRepository = postInteractionRepository,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager
        )
        advanceUntilIdle()

        val post = viewModel.uiState.value.posts[0]
        viewModel.toggleLike(post)
        advanceUntilIdle()

        coVerify { postInteractionRepository.toggleLike(any()) }
    }

    @Test
    fun `toggleRepost in BookmarksViewModel calls postInteractionRepository`() = runTest {
        val postView = makePostView(postUri)
        val bookmarkView = AppBskyBookmarkDefsBookmarkView(
            subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID("bafytest")),
            item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(postView)
        )
        coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns Result.success(
            BookmarksPage(items = listOf(bookmarkView), cursor = null)
        )
        coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)

        val viewModel = BookmarksViewModel(
            bookmarkRepository = bookmarkRepository,
            postInteractionRepository = postInteractionRepository,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager
        )
        advanceUntilIdle()

        val post = viewModel.uiState.value.posts[0]
        viewModel.toggleRepost(post)
        advanceUntilIdle()

        coVerify { postInteractionRepository.toggleRepost(any()) }
    }
}
