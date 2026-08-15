package blue.catbird.feature.bookmarks

import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.data.repository.Bookmark
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.petrel.generated.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val bookmarkRepository: BookmarkRepository = mockk(relaxed = true)
    private val atProtoClient: ATProtoClient = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)

    private val bookmarksFlow = MutableStateFlow<List<Bookmark>>(emptyList())
    private val postUri = "at://did:plc:test/app.bsky.feed.post/1"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkStatic("blue.catbird.petrel.generated.AppBskyFeedGetPostsKt")
        coEvery { bookmarkRepository.bookmarks() } returns bookmarksFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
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
                pronouns = null,
                avatar = null,
                associated = null,
                viewer = null,
                labels = null,
                createdAt = null,
                verification = null,
                status = null,
                debug = null,
            ),
            record = record,
            embed = null,
            bookmarkCount = null,
            replyCount = 0,
            repostCount = 0,
            likeCount = 5,
            quoteCount = 0,
            indexedAt = ATProtocolDate("2024-01-01T00:00:00Z"),
            viewer = AppBskyFeedDefsViewerState(
                repost = null,
                like = null,
                bookmarked = null,
                threadMuted = null,
                replyDisabled = null,
                embeddingDisabled = null,
                pinned = null,
            ),
            labels = null,
            threadgate = null,
            debug = null,
        )
    }

    @Test
    fun `toggleLike in BookmarksViewModel updates state optimistically and rolls back on failure`() = runTest {
        val mockResponse = mockk<ATProtoResponse<AppBskyFeedGetPostsOutput>>()
        every { mockResponse.responseCode } returns 200
        every { mockResponse.data } returns AppBskyFeedGetPostsOutput(
            posts = listOf(makePostView(postUri))
        )
        coEvery { any<ATProtoClient.App.Bsky.Feed>().getPosts(any()) } returns mockResponse

        coEvery { postInteractionService.like(any(), any()) } returns Result.success("new-like-uri")
        coEvery { postInteractionService.unlike(any()) } returns Result.success(Unit)

        val viewModel = BookmarksViewModel(
            bookmarkRepository = bookmarkRepository,
            atProtoClient = atProtoClient,
            postInteractionService = postInteractionService
        )

        // Setup bookmark list and wait for loading
        bookmarksFlow.value = listOf(Bookmark(postUri = postUri, postCid = "bafytest", addedAt = "2024-01-01T00:00:00Z"))
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.posts.size)
        val initialPost = viewModel.uiState.value.posts[0]
        assertNull(initialPost.likeUri)
        assertEquals(5, initialPost.likeCount)

        // 1. Toggle like (Optimistic like)
        viewModel.toggleLike(initialPost)
        var postAfterOptimisticLike = viewModel.uiState.value.posts[0]
        assertEquals("optimistic_temp_uri", postAfterOptimisticLike.likeUri)
        assertEquals(6, postAfterOptimisticLike.likeCount)

        // After network call finishes (Success)
        advanceUntilIdle()
        var postAfterSuccessLike = viewModel.uiState.value.posts[0]
        assertEquals("new-like-uri", postAfterSuccessLike.likeUri)
        assertEquals(6, postAfterSuccessLike.likeCount)

        // 2. Toggle like (Optimistic unlike)
        viewModel.toggleLike(postAfterSuccessLike)
        var postAfterOptimisticUnlike = viewModel.uiState.value.posts[0]
        assertNull(postAfterOptimisticUnlike.likeUri)
        assertEquals(5, postAfterOptimisticUnlike.likeCount)

        // After network call finishes (Success)
        advanceUntilIdle()
        var postAfterSuccessUnlike = viewModel.uiState.value.posts[0]
        assertNull(postAfterSuccessUnlike.likeUri)
        assertEquals(5, postAfterSuccessUnlike.likeCount)

        // 3. Toggle like (Fail)
        coEvery { postInteractionService.like(any(), any()) } returns Result.failure(Exception("Network Error"))
        viewModel.toggleLike(postAfterSuccessUnlike)
        
        // Optimistic update check
        var postBeforeFailure = viewModel.uiState.value.posts[0]
        assertEquals("optimistic_temp_uri", postBeforeFailure.likeUri)
        assertEquals(6, postBeforeFailure.likeCount)

        // Network call fails, should roll back to original target values (likeUri = null, likeCount = 5)
        advanceUntilIdle()
        var postAfterFailure = viewModel.uiState.value.posts[0]
        assertNull(postAfterFailure.likeUri)
        assertEquals(5, postAfterFailure.likeCount)
        assertEquals("Network Error", viewModel.uiState.value.error)

        // Clear error
        viewModel.clearError()
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `toggleRepost in BookmarksViewModel updates state optimistically and rolls back on failure`() = runTest {
        val mockResponse = mockk<ATProtoResponse<AppBskyFeedGetPostsOutput>>()
        every { mockResponse.responseCode } returns 200
        every { mockResponse.data } returns AppBskyFeedGetPostsOutput(
            posts = listOf(makePostView(postUri))
        )
        coEvery { any<ATProtoClient.App.Bsky.Feed>().getPosts(any()) } returns mockResponse

        coEvery { postInteractionService.repost(any(), any()) } returns Result.success("new-repost-uri")
        coEvery { postInteractionService.unrepost(any()) } returns Result.success(Unit)

        val viewModel = BookmarksViewModel(
            bookmarkRepository = bookmarkRepository,
            atProtoClient = atProtoClient,
            postInteractionService = postInteractionService
        )

        // Setup bookmark list and wait for loading
        bookmarksFlow.value = listOf(Bookmark(postUri = postUri, postCid = "bafytest", addedAt = "2024-01-01T00:00:00Z"))
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.posts.size)
        val initialPost = viewModel.uiState.value.posts[0]
        assertNull(initialPost.repostUri)
        assertEquals(0, initialPost.repostCount)

        // 1. Toggle repost (Optimistic repost)
        viewModel.toggleRepost(initialPost)
        var postAfterOptimisticRepost = viewModel.uiState.value.posts[0]
        assertEquals("optimistic_temp_uri", postAfterOptimisticRepost.repostUri)
        assertEquals(1, postAfterOptimisticRepost.repostCount)

        // After network call finishes (Success)
        advanceUntilIdle()
        var postAfterSuccessRepost = viewModel.uiState.value.posts[0]
        assertEquals("new-repost-uri", postAfterSuccessRepost.repostUri)
        assertEquals(1, postAfterSuccessRepost.repostCount)

        // 2. Toggle repost (Optimistic unrepost)
        viewModel.toggleRepost(postAfterSuccessRepost)
        var postAfterOptimisticUnrepost = viewModel.uiState.value.posts[0]
        assertNull(postAfterOptimisticUnrepost.repostUri)
        assertEquals(0, postAfterOptimisticUnrepost.repostCount)

        // After network call finishes (Success)
        advanceUntilIdle()
        var postAfterSuccessUnrepost = viewModel.uiState.value.posts[0]
        assertNull(postAfterSuccessUnrepost.repostUri)
        assertEquals(0, postAfterSuccessUnrepost.repostCount)

        // 3. Toggle repost (Fail)
        coEvery { postInteractionService.repost(any(), any()) } returns Result.failure(Exception("Network Error"))
        viewModel.toggleRepost(postAfterSuccessUnrepost)
        
        // Optimistic update check
        var postBeforeFailure = viewModel.uiState.value.posts[0]
        assertEquals("optimistic_temp_uri", postBeforeFailure.repostUri)
        assertEquals(1, postBeforeFailure.repostCount)

        // Network call fails, should roll back to original target values (repostUri = null, repostCount = 0)
        advanceUntilIdle()
        var postAfterFailure = viewModel.uiState.value.posts[0]
        assertNull(postAfterFailure.repostUri)
        assertEquals(0, postAfterFailure.repostCount)
        assertEquals("Network Error", viewModel.uiState.value.error)

        // Clear error
        viewModel.clearError()
        assertNull(viewModel.uiState.value.error)
    }
}
