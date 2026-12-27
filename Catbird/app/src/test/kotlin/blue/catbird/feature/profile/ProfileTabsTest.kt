package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.data.repository.LabelerRepository
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileAssociated
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.live.LiveStatusResolver
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileTabsTest {
    private val testDispatcher = StandardTestDispatcher()
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val labelerRepository: LabelerRepository = mockk(relaxed = true)
    private val listRepository: ListRepository = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val moderationEngine: ModerationEngine = mockk(relaxed = true)
    private val postShadowManager = PostShadowManager()
    private val profileShadowManager = ProfileShadowManager()
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val sessionManager: SessionManager = mockk(relaxed = true)
    private val liveStatusResolver = LiveStatusResolver()

    private fun mockPreferences() =
        BskyPreferences(
            moderationPrefs =
                ModerationPrefs(
                    adultContentEnabled = false,
                    labels = emptyMap(),
                    labelersPrefs = emptyMap(),
                    labelers = emptyList(),
                    mutedWords = emptyList(),
                    hiddenPosts = emptySet(),
                ),
            savedFeeds = emptyList(),
            feedViewPrefs = FeedViewPrefs(),
            threadViewPrefs = ThreadViewPrefs(),
            interests = emptyList(),
            birthDate = null,
            verificationHideBadges = false,
            postInteractionSettings = null,
            passthrough = emptyList(),
        )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns MutableStateFlow(mockPreferences())
        every { moderationEngine.moderateProfile(any()) } returns
            blue.catbird.services.moderation
                .ModerationDecision(emptyList(), false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(did: String): ProfileViewModel {
        return ProfileViewModel(
            savedStateHandle = SavedStateHandle(mapOf("did" to did)),
            profileRepository = profileRepository,
            labelerRepository = labelerRepository,
            listRepository = listRepository,
            preferencesRepository = preferencesRepository,
            moderationEngine = moderationEngine,
            postShadowManager = postShadowManager,
            profileShadowManager = profileShadowManager,
            postInteractionService = postInteractionService,
            sessionManager = sessionManager,
            liveStatusResolver = liveStatusResolver,
            activitySubscriptionRepository = io.mockk.mockk(relaxed = true),
            blueskyConversationRepository = io.mockk.mockk(relaxed = true),
        )
    }

    @Test
    fun `selecting a tab triggers load and switches selected tab`() =
        runTest {
            val did = "did:plc:alice"
            val profile = makeProfile(did)
            val mockSession =
                SessionData(
                    did = did,
                    email = "alice@example.com",
                    handle = "alice.bsky.social",
                )

            every { sessionManager.getSession() } returns mockSession
            coEvery { profileRepository.getProfile(did) } returns Result.success(profile)

            val postsPage =
                FeedPage(
                    posts = listOf(makeFeedPost("at://did:plc:alice/app.bsky.feed.post/1")),
                    cursor = "cursor1",
                    hasMore = true,
                )
            val repliesPage =
                FeedPage(
                    posts = listOf(makeFeedPost("at://did:plc:alice/app.bsky.feed.post/2")),
                    cursor = "cursor2",
                    hasMore = true,
                )

            coEvery { profileRepository.getAuthorFeed(did, "posts_and_author_threads", null, true) } returns Result.success(postsPage)
            coEvery { profileRepository.getAuthorFeed(did, "posts_with_replies", null, false) } returns Result.success(repliesPage)

            val viewModel = createViewModel(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }

            // Run initial load (POSTS)
            advanceUntilIdle()

            // Verify POSTS load triggered once
            coVerify(exactly = 1) { profileRepository.getAuthorFeed(did, "posts_and_author_threads", null, true) }
            assertEquals(1, viewModel.uiState.value.currentPosts.size)

            // Select REPLIES
            viewModel.selectTab(ProfileTab.REPLIES)
            advanceUntilIdle()

            // Verify REPLIES load triggered once
            coVerify(exactly = 1) { profileRepository.getAuthorFeed(did, "posts_with_replies", null, false) }
            assertEquals(1, viewModel.uiState.value.currentPosts.size)
        }

    @Test
    fun `likes tab is hidden for other users profiles but shown for own profile`() =
        runTest {
            val myDid = "did:plc:alice"
            val otherDid = "did:plc:bob"

            val ownProfile = makeProfile(myDid)
            val otherProfile = makeProfile(otherDid)

            val mockSession =
                SessionData(
                    did = myDid,
                    email = "alice@example.com",
                    handle = "alice.bsky.social",
                )

            every { sessionManager.getSession() } returns mockSession
            coEvery { profileRepository.getProfile(myDid) } returns Result.success(ownProfile)
            coEvery { profileRepository.getProfile(otherDid) } returns Result.success(otherProfile)
            coEvery { profileRepository.getAuthorFeed(any(), any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val ownViewModel = createViewModel(myDid)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { ownViewModel.uiState.collect() }
            advanceUntilIdle()
            assertTrue(
                ownViewModel.uiState.value.visibleTabs
                    .contains(ProfileTab.LIKES),
            )

            val otherViewModel = createViewModel(otherDid)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { otherViewModel.uiState.collect() }
            advanceUntilIdle()
            assertFalse(
                otherViewModel.uiState.value.visibleTabs
                    .contains(ProfileTab.LIKES),
            )
        }

    private fun makeProfile(did: String) =
        ProfileDetailed(
            did = did,
            handle = "alice.bsky.social",
            displayName = "Alice",
            description = "Hello world",
            avatarUrl = null,
            bannerUrl = null,
            followersCount = 42,
            followsCount = 10,
            postsCount = 100,
            viewer = ProfileViewerState(),
            associated = ProfileAssociated(),
        )

    private fun makeFeedPost(uri: String) =
        FeedPost(
            uri = uri,
            cid = "cid",
            author =
                FeedAuthor(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                ),
            text = "Post text",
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
            reply = null,
        )
}
