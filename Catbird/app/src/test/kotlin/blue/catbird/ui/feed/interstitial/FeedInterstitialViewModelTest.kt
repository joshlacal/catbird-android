package blue.catbird.ui.feed.interstitial

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.feed.FeedFetchResult
import blue.catbird.data.feed.FeedSource
import blue.catbird.data.feed.FeedSourceFactory
import blue.catbird.data.repository.FollowProgressGuideRepository
import blue.catbird.data.repository.FollowProgressState
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.TrendingTopic
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedInterstitialViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var followProgressGuideRepository: FollowProgressGuideRepository
    private lateinit var searchRepository: SearchRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var feedSourceFactory: FeedSourceFactory
    private lateinit var moderationEngine: ModerationEngine
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var accountManager: AccountManager

    private val progressFlow =
        MutableStateFlow(
            FollowProgressState(
                followCount = 2,
                goal = 10,
                isDismissed = false,
                isHydrated = false,
            ),
        )
    private val trendingTopicsDisabledFlow = MutableStateFlow(false)
    private val trendingVideosDisabledFlow = MutableStateFlow(false)
    private val currentDidFlow = MutableStateFlow<String?>("did:plc:alice")

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        followProgressGuideRepository = mockk(relaxed = true)
        searchRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        feedSourceFactory = mockk(relaxed = true)
        moderationEngine = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        accountManager = mockk(relaxed = true)

        every { followProgressGuideRepository.currentState(any()) } returns progressFlow.value
        every { followProgressGuideRepository.observeState() } returns progressFlow
        every { settingsRepository.trendingTopicsDisabled } answers { trendingTopicsDisabledFlow.value }
        every { settingsRepository.observeTrendingTopicsDisabled() } returns trendingTopicsDisabledFlow
        every { settingsRepository.trendingVideosDisabled } answers { trendingVideosDisabledFlow.value }
        every { settingsRepository.observeTrendingVideosDisabled() } returns trendingVideosDisabledFlow
        every { accountManager.currentDid } returns currentDidFlow

        every { moderationEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): FeedInterstitialViewModel =
        FeedInterstitialViewModel(
            followProgressGuideRepository = followProgressGuideRepository,
            searchRepository = searchRepository,
            profileRepository = profileRepository,
            feedSourceFactory = feedSourceFactory,
            moderationEngine = moderationEngine,
            settingsRepository = settingsRepository,
            accountManager = accountManager,
        )

    private fun sampleTopic(): TrendingTopic =
        TrendingTopic(
            topic = "kotlin",
            displayName = "Kotlin",
            link = "/topic/kotlin",
            description = null,
            postCount = 42,
            category = null,
            status = null,
            actorAvatarUrls = emptyList(),
        )

    private fun sampleUser(
        did: String,
        handle: String,
        displayName: String? = null,
    ): ProfileView =
        ProfileView(
            did = did,
            handle = handle,
            displayName = displayName,
            avatarUrl = null,
            description = null,
        )

    private fun sampleVideoPost(): FeedPost =
        FeedPost(
            uri = "at://did:plc:v/app.bsky.feed.post/1",
            cid = "cid1",
            author =
                FeedAuthor(
                    did = "did:plc:v",
                    handle = "vid.bsky.social",
                    displayName = "Vid",
                    avatarUrl = null,
                ),
            text = "Watch this",
            indexedAt = "2026-12-27T00:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed =
                FeedEmbed.Video(
                    playlist = "https://video.example/1.m3u8",
                    thumbnail = "https://img.example/1.jpg",
                    alt = "Demo",
                ),
            labels = emptyList(),
            reason = null,
            reply = null,
        )

    @Test
    fun `lazy discovery fetches cache per session and do not re-fetch on repeated calls`() =
        runTest {
            val topic = sampleTopic()
            val user = sampleUser(did = "did:plc:u1", handle = "u1.bsky.social", displayName = "User 1")
            val videoPost = sampleVideoPost()
            val feedSource = mockk<FeedSource>()
            coEvery { searchRepository.getTrends(any()) } returns Result.success(listOf(topic))
            coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } returns Result.success(listOf(user))
            every { feedSourceFactory.create(any()) } returns feedSource
            coEvery { feedSource.fetch(null, any()) } returns FeedFetchResult(posts = listOf(videoPost), cursor = null)

            val vm = createViewModel()
            vm.ensureTrendsLoaded()
            vm.ensureTrendsLoaded()
            vm.ensureSuggestedFollowsLoaded()
            vm.ensureSuggestedFollowsLoaded()
            vm.ensureTrendingVideosLoaded()
            vm.ensureTrendingVideosLoaded()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(listOf(topic), state.trends)
            assertEquals(listOf(user), state.suggestedFollows)
            assertEquals(1, state.trendingVideos.size)
            assertEquals("vid.bsky.social", state.trendingVideos.first().authorHandle)
            coVerify(exactly = 1) { searchRepository.getTrends(any()) }
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore(any(), any()) }
            coVerify(exactly = 1) { feedSource.fetch(null, any()) }
        }

    @Test
    fun `disabled trending settings suppress network fetches and failed fetches collapse quietly`() =
        runTest {
            trendingTopicsDisabledFlow.value = true
            trendingVideosDisabledFlow.value = true
            coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } returns Result.failure(RuntimeException("offline"))

            val vm = createViewModel()
            vm.ensureTrendsLoaded()
            vm.ensureTrendingVideosLoaded()
            vm.ensureSuggestedFollowsLoaded()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.trends.isEmpty())
            assertTrue(state.trendingVideos.isEmpty())
            assertTrue(state.suggestedFollows.isEmpty())
            coVerify(exactly = 0) { searchRepository.getTrends(any()) }
            verify(exactly = 0) { feedSourceFactory.create(any()) }
        }

    @Test
    fun `inline follow calls ProfileRepository and reverts cleanly on failure`() =
        runTest {
            val user =
                ProfileView(
                    did = "did:plc:u2",
                    handle = "u2.bsky.social",
                    displayName = "User 2",
                    avatarUrl = null,
                    description = null,
                )
            coEvery { profileRepository.followUser("did:plc:u2") } returns
                Result.success("at://did:plc:alice/app.bsky.graph.follow/1")
            coEvery { profileRepository.unfollowUser("at://did:plc:alice/app.bsky.graph.follow/1") } returns
                Result.success(Unit)

            val vm = createViewModel()
            vm.toggleFollowSuggestedUser(user)
            advanceUntilIdle()
            assertTrue("did:plc:u2" in vm.uiState.value.followedDids)

            vm.toggleFollowSuggestedUser(user)
            advanceUntilIdle()
            assertFalse("did:plc:u2" in vm.uiState.value.followedDids)

            // Failure reverts optimistic follow
            val failing =
                ProfileView(
                    did = "did:plc:fail",
                    handle = "fail.bsky.social",
                    displayName = null,
                    avatarUrl = null,
                    description = null,
                )
            coEvery { profileRepository.followUser("did:plc:fail") } returns Result.failure(RuntimeException("500"))
            vm.toggleFollowSuggestedUser(failing)
            advanceUntilIdle()
            assertFalse("did:plc:fail" in vm.uiState.value.followedDids)
        }

    @Test
    fun `in-flight follow completion after account switch does not pollute new account state`() =
        runTest {
            val pendingFollow = CompletableDeferred<Result<String>>()
            val target = sampleUser(did = "did:plc:target", handle = "target.bsky.social")
            coEvery { profileRepository.followUser(target.did) } coAnswers { pendingFollow.await() }

            val vm = createViewModel()
            vm.toggleFollowSuggestedUser(target)
            runCurrent()
            assertTrue(target.did in vm.uiState.value.inFlightFollowDids)

            // Switch account before the follow RPC completes.
            currentDidFlow.value = "did:plc:bob"
            runCurrent()
            val afterSwitch = vm.uiState.value
            assertTrue(afterSwitch.followedDids.isEmpty())
            assertTrue(afterSwitch.followUris.isEmpty())
            assertTrue(afterSwitch.inFlightFollowDids.isEmpty())

            pendingFollow.complete(Result.success("at://did:plc:alice/app.bsky.graph.follow/99"))
            advanceUntilIdle()

            val afterComplete = vm.uiState.value
            assertFalse(target.did in afterComplete.followedDids)
            assertTrue(afterComplete.followUris.isEmpty())
            assertTrue(afterComplete.inFlightFollowDids.isEmpty())
        }
}
