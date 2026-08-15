package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FollowPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileDetailed
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import blue.catbird.services.interactions.PostInteractionService

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileTabsTest {

    private val testDispatcher = StandardTestDispatcher()
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `selecting a tab triggers exactly one load and revisiting does not refetch`() = runTest {
        val did = "did:plc:alice"
        val profile = makeProfile(did)
        val mockSession = SessionData(
            did = did,
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        every { sessionManager.getSession() } returns mockSession
        coEvery { profileRepository.getProfile(did) } returns Result.success(profile)

        val postsPage = FeedPage(
            posts = listOf(makeFeedPost("at://did:plc:alice/app.bsky.feed.post/1")),
            cursor = "cursor1",
            hasMore = true
        )
        val repliesPage = FeedPage(
            posts = listOf(makeFeedPost("at://did:plc:alice/app.bsky.feed.post/2")),
            cursor = "cursor2",
            hasMore = true
        )

        coEvery { profileRepository.getAuthorFeed(did, "posts_no_replies", null) } returns Result.success(postsPage)
        coEvery { profileRepository.getAuthorFeed(did, "posts_with_replies", null) } returns Result.success(repliesPage)

        val savedStateHandle = SavedStateHandle(mapOf("did" to did))
        val viewModel = ProfileViewModel(
            savedStateHandle = savedStateHandle,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            postInteractionService = postInteractionService
        )

        // Run initial load (POSTS)
        advanceUntilIdle()

        // Verify POSTS load triggered once
        coVerify(exactly = 1) { profileRepository.getAuthorFeed(did, "posts_no_replies", null) }
        assertEquals(1, viewModel.uiState.value.currentPosts.size)

        // Select REPLIES
        viewModel.selectTab(ProfileTab.REPLIES)
        advanceUntilIdle()

        // Verify REPLIES load triggered once
        coVerify(exactly = 1) { profileRepository.getAuthorFeed(did, "posts_with_replies", null) }
        assertEquals(1, viewModel.uiState.value.currentPosts.size)

        // Switch back to POSTS
        viewModel.selectTab(ProfileTab.POSTS)
        advanceUntilIdle()

        // Verify POSTS load was NOT triggered again (still exactly 1)
        coVerify(exactly = 1) { profileRepository.getAuthorFeed(did, "posts_no_replies", null) }
        assertEquals(1, viewModel.uiState.value.currentPosts.size)
    }

    @Test
    fun `likes tab is hidden for other users profiles but shown for own profile`() = runTest {
        val myDid = "did:plc:alice"
        val otherDid = "did:plc:bob"

        val ownProfile = makeProfile(myDid)
        val otherProfile = makeProfile(otherDid)

        val mockSession = SessionData(
            did = myDid,
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        every { sessionManager.getSession() } returns mockSession
        coEvery { profileRepository.getProfile(myDid) } returns Result.success(ownProfile)
        coEvery { profileRepository.getProfile(otherDid) } returns Result.success(otherProfile)
        coEvery { profileRepository.getAuthorFeed(any(), any(), any()) } returns
            Result.success(FeedPage(emptyList(), null, false))
        coEvery { profileRepository.getActorLikes(any(), any(), any()) } returns
            Result.success(FeedPage(emptyList(), null, false))
        coEvery { profileRepository.getKnownFollowers(any(), any()) } returns
            Result.success(FollowPage(emptyList(), null, false))

        // 1. Viewing own profile
        val ownSavedStateHandle = SavedStateHandle(mapOf("did" to myDid))
        val ownViewModel = ProfileViewModel(
            savedStateHandle = ownSavedStateHandle,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            postInteractionService = postInteractionService
        )
        advanceUntilIdle()

        assertTrue(ownViewModel.uiState.value.isOwnProfile)
        assertTrue(ownViewModel.uiState.value.tabs.contains(ProfileTab.LIKES))

        // 2. Viewing other profile
        val otherSavedStateHandle = SavedStateHandle(mapOf("did" to otherDid))
        val otherViewModel = ProfileViewModel(
            savedStateHandle = otherSavedStateHandle,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            postInteractionService = postInteractionService
        )
        advanceUntilIdle()

        assertFalse(otherViewModel.uiState.value.isOwnProfile)
        assertFalse(otherViewModel.uiState.value.tabs.contains(ProfileTab.LIKES))
    }

    // ── Test helpers ─────────────────────────────────────────────────────────

    private fun makeProfile(did: String) = ProfileDetailed(
        did = did,
        handle = "alice.bsky.social",
        displayName = "Alice",
        description = "Hello world",
        avatarUrl = null,
        bannerUrl = null,
        followersCount = 42,
        followsCount = 10,
        postsCount = 100,
        isFollowing = false,
        isFollowedBy = false,
        followUri = null,
        isBlocked = false,
        blockUri = null,
        isMuted = false,
        labels = emptyList(),
        indexedAt = "2024-01-01T00:00:00Z"
    )

    private fun makeFeedPost(uri: String) = FeedPost(
        uri = uri,
        cid = "bafyrei123",
        author = FeedAuthor(
            did = "did:plc:alice",
            handle = "alice.bsky.social",
            displayName = "Alice",
            avatarUrl = null
        ),
        text = "Hello world",
        indexedAt = "2024-01-01T00:00:00Z",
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
        reply = null
    )

    @Test
    fun `toggleLike in ProfileViewModel updates state optimistically and rolls back on failure`() = runTest {
        val did = "did:plc:alice"
        val profile = makeProfile(did)
        val mockSession = SessionData(
            did = did,
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        every { sessionManager.getSession() } returns mockSession
        coEvery { profileRepository.getProfile(did) } returns Result.success(profile)

        val post = makeFeedPost("at://did:plc:alice/app.bsky.feed.post/1").copy(likeCount = 5, likeUri = null)
        val postsPage = FeedPage(
            posts = listOf(post),
            cursor = "cursor1",
            hasMore = false
        )
        coEvery { profileRepository.getAuthorFeed(did, "posts_no_replies", null) } returns Result.success(postsPage)

        val savedStateHandle = SavedStateHandle(mapOf("did" to did))
        val viewModel = ProfileViewModel(
            savedStateHandle = savedStateHandle,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            postInteractionService = postInteractionService
        )

        advanceUntilIdle()

        coEvery { postInteractionService.like(post.uri, post.cid) } returns Result.success("at://did:plc:alice/app.bsky.feed.like/new-like")

        viewModel.toggleLike(post.uri)

        var currentPost = viewModel.uiState.value.currentPosts[0]
        assertEquals("optimistic_temp_uri", currentPost.likeUri)
        assertEquals(6, currentPost.likeCount)

        advanceUntilIdle()

        currentPost = viewModel.uiState.value.currentPosts[0]
        assertEquals("at://did:plc:alice/app.bsky.feed.like/new-like", currentPost.likeUri)
        assertEquals(6, currentPost.likeCount)

        coEvery { postInteractionService.unlike("at://did:plc:alice/app.bsky.feed.like/new-like") } returns Result.success(Unit)

        viewModel.toggleLike(post.uri)

        currentPost = viewModel.uiState.value.currentPosts[0]
        assertEquals(null, currentPost.likeUri)
        assertEquals(5, currentPost.likeCount)

        advanceUntilIdle()

        currentPost = viewModel.uiState.value.currentPosts[0]
        assertEquals(null, currentPost.likeUri)
        assertEquals(5, currentPost.likeCount)

        coEvery { postInteractionService.like(post.uri, post.cid) } returns Result.failure(Exception("Network Error"))

        viewModel.toggleLike(post.uri)

        currentPost = viewModel.uiState.value.currentPosts[0]
        assertEquals("optimistic_temp_uri", currentPost.likeUri)
        assertEquals(6, currentPost.likeCount)

        advanceUntilIdle()

        currentPost = viewModel.uiState.value.currentPosts[0]
        assertEquals(null, currentPost.likeUri)
        assertEquals(5, currentPost.likeCount)
        assertEquals("Network Error", viewModel.uiState.value.error)
    }
}
