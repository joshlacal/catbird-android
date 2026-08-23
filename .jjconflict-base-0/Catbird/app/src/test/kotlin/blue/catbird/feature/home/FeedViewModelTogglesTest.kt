package blue.catbird.feature.home

import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.FeedRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedState
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Regression tests for the like/repost toggle contract (QA: repeated heart taps
 * on the Android feed created duplicate like records on the PDS instead of
 * unliking, because a memoized Compose lambda dispatched a stale [FeedPost]).
 *
 * The fix makes [FeedViewModel.toggleLike]/[FeedViewModel.toggleRepost] take a
 * URI and resolve the current post from state, so a second tap always sees the
 * live (already-liked) post and unlikes it. These tests assert that two taps on
 * the same URI issue exactly one create + one delete — never two creates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FeedViewModelTogglesTest {

    private val testDispatcher = StandardTestDispatcher()
    private val postUri = "at://did:plc:test/app.bsky.feed.post/1"

    private lateinit var feedRepository: FeedRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var bookmarkRepository: BookmarkRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        feedRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        atProtoClient = mockk(relaxed = true)
        postInteractionService = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        bookmarkRepository = mockk(relaxed = true)

        // Feed loads a single post that is neither liked nor reposted.
        every { feedRepository.getTimeline(any(), any()) } returns
            flowOf(FeedState.Success(listOf(makePost()), cursor = null, hasMore = false))
        coEvery { feedRepository.getSavedFeeds() } returns Result.success(emptyList())

        // No filters applied.
        every { settingsRepository.observeFeedHideReplies() } returns flowOf(false)
        every { settingsRepository.observeFeedHideReposts() } returns flowOf(false)
        every { settingsRepository.observeFeedHideQuotePosts() } returns flowOf(false)

        // Skip avatar load.
        every { atProtoClient.getDid() } returns null

        coEvery { postInteractionService.like(any(), any()) } returns Result.success(LIKE_URI)
        coEvery { postInteractionService.unlike(any()) } returns Result.success(Unit)
        coEvery { postInteractionService.repost(any(), any()) } returns Result.success(REPOST_URI)
        coEvery { postInteractionService.unrepost(any()) } returns Result.success(Unit)
        coEvery { profileRepository.muteUser(any()) } returns Result.success(Unit)
        coEvery { profileRepository.blockUser(any()) } returns Result.success("at://did:plc:test/app.bsky.graph.block/block-rkey")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = FeedViewModel(
        feedRepository = feedRepository,
        profileRepository = profileRepository,
        atProtoClient = atProtoClient,
        postInteractionService = postInteractionService,
        settingsRepository = settingsRepository,
        bookmarkRepository = bookmarkRepository,
    )

    @Test
    fun `toggleBookmark adds then removes bookmark`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.toggleBookmark(postUri)
        advanceUntilIdle()
        viewModel.uiState.value.posts.first { it.uri == postUri }.let {
            assertTrue(it.isBookmarked)
        }
        verify(exactly = 1) { bookmarkRepository.add(postUri, CID) }

        viewModel.toggleBookmark(postUri)
        advanceUntilIdle()
        viewModel.uiState.value.posts.first { it.uri == postUri }.let {
            assertFalse(it.isBookmarked)
        }
        verify(exactly = 1) { bookmarkRepository.remove(postUri) }
    }

    @Test
    fun `muteAuthor calls profileRepository muteUser`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.muteAuthor("did:plc:test")
        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.muteUser("did:plc:test") }
    }

    @Test
    fun `blockAuthor calls profileRepository blockUser`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.blockAuthor("did:plc:test")
        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.blockUser("did:plc:test") }
    }

    @Test
    fun `second like tap unlikes instead of creating a duplicate like`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        // First tap: like.
        viewModel.toggleLike(postUri)
        advanceUntilIdle()
        viewModel.uiState.value.posts.first { it.uri == postUri }.let {
            assertEquals(LIKE_URI, it.likeUri)
            assertEquals(6, it.likeCount)
        }

        // Second tap on the SAME uri: must unlike, back to the original state.
        viewModel.toggleLike(postUri)
        advanceUntilIdle()
        viewModel.uiState.value.posts.first { it.uri == postUri }.let {
            assertNull(it.likeUri)
            assertEquals(5, it.likeCount)
        }

        // The crux: exactly one create and one delete — never two creates.
        coVerify(exactly = 1) { postInteractionService.like(postUri, CID) }
        coVerify(exactly = 1) { postInteractionService.unlike(LIKE_URI) }
    }

    @Test
    fun `second repost tap unreposts instead of creating a duplicate repost`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.toggleRepost(postUri)
        advanceUntilIdle()
        viewModel.uiState.value.posts.first { it.uri == postUri }.let {
            assertEquals(REPOST_URI, it.repostUri)
            assertEquals(4, it.repostCount)
        }

        viewModel.toggleRepost(postUri)
        advanceUntilIdle()
        viewModel.uiState.value.posts.first { it.uri == postUri }.let {
            assertNull(it.repostUri)
            assertEquals(3, it.repostCount)
        }

        coVerify(exactly = 1) { postInteractionService.repost(postUri, CID) }
        coVerify(exactly = 1) { postInteractionService.unrepost(REPOST_URI) }
    }

    @Test
    fun `toggleLike on an unknown uri is a no-op`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.toggleLike("at://did:plc:test/app.bsky.feed.post/does-not-exist")
        advanceUntilIdle()

        coVerify(exactly = 0) { postInteractionService.like(any(), any()) }
        coVerify(exactly = 0) { postInteractionService.unlike(any()) }
    }

    private fun makePost() = FeedPost(
        uri = postUri,
        cid = CID,
        author = FeedAuthor(
            did = "did:plc:test",
            handle = "test.bsky.social",
            displayName = "Test User",
            avatarUrl = null,
        ),
        text = "Post text",
        indexedAt = "2024-01-01T00:00:00.000Z",
        replyCount = 0,
        repostCount = 3,
        likeCount = 5,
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

    private companion object {
        const val CID = "cid-1"
        const val LIKE_URI = "at://did:plc:test/app.bsky.feed.like/like-rkey"
        const val REPOST_URI = "at://did:plc:test/app.bsky.feed.repost/repost-rkey"
    }
}
