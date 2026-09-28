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
import blue.catbird.services.feed.ShadowUri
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
class ProfileViewModelTest {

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

    private fun mockPreferences() = BskyPreferences(
        moderationPrefs = ModerationPrefs(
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
        every { moderationEngine.moderateProfile(any()) } returns blue.catbird.services.moderation.ModerationDecision(emptyList(), false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `labeler profile puts Labels first and hides Media and Videos`() {
        val p = makeProfile("did:plc:labeler").copy(
            associated = ProfileAssociated(
                listsCount = 3,
                feedgensCount = 0,
                starterPacksCount = 1,
                isLabeler = true,
                chatAllowIncoming = null,
                allowSubscriptions = null,
            )
        )
        val tabs = profileTabs(p, isMe = false, hasSession = true)
        assertEquals(ProfileTab.LABELS, tabs.first())
        assertFalse(ProfileTab.MEDIA in tabs)
        assertFalse(ProfileTab.VIDEOS in tabs)
        assertTrue(ProfileTab.LISTS in tabs) // 3 lists - 1 starterpack = 2 > 0
    }

    @Test
    fun `own profile shows Likes tab and Feeds tab`() {
        val p = makeProfile("did:plc:me").copy(
            associated = ProfileAssociated(listsCount = 0, feedgensCount = 0, starterPacksCount = 0)
        )
        val tabs = profileTabs(p, isMe = true, hasSession = true)
        assertTrue(ProfileTab.LIKES in tabs)
        assertTrue(ProfileTab.FEEDS in tabs)
        assertTrue(ProfileTab.STARTER_PACKS in tabs)
    }

    @Test
    fun `other user profile without feeds hides Feeds and Likes tabs`() {
        val p = makeProfile("did:plc:other").copy(
            associated = ProfileAssociated(listsCount = 0, feedgensCount = 0, starterPacksCount = 0)
        )
        val tabs = profileTabs(p, isMe = false, hasSession = true)
        assertFalse(ProfileTab.LIKES in tabs)
        assertFalse(ProfileTab.FEEDS in tabs)
        assertFalse(ProfileTab.STARTER_PACKS in tabs)
    }

    @Test
    fun `profile shadow updates flip viewer following state dynamically`() = runTest {
        val did = "did:plc:target"
        val profile = makeProfile(did).copy(viewer = ProfileViewerState(following = null))

        every { sessionManager.getSession() } returns SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
        coEvery { profileRepository.getProfile(did) } returns Result.success(profile)
        coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns Result.success(FeedPage(emptyList(), null, false))

        val vm = ProfileViewModel(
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
        )

        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
        advanceUntilIdle()
        assertFalse(vm.uiState.value.profile?.isFollowing ?: true)

        // Shadow update external to ViewModel
        profileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Set("at://did:plc:me/app.bsky.graph.follow/1")) }
        advanceUntilIdle()

        assertTrue(vm.uiState.value.profile?.isFollowing ?: false)
    }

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
        viewer = ProfileViewerState(),
        associated = ProfileAssociated(),
    )
}
