package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.data.repository.ActivitySubscriptionRepository
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.LabelerRepository
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ConvoAvailability
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.ProfileAssociated
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.live.LiveStatusResolver
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
class ProfileDirectMessageTest {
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
    private val activitySubscriptionRepository: ActivitySubscriptionRepository = mockk(relaxed = true)
    private val blueskyConversationRepository: BlueskyConversationRepository = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns
            MutableStateFlow(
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
                ),
            )
        every { moderationEngine.moderateProfile(any()) } returns ModerationDecision(emptyList(), false)
        every { sessionManager.getSession() } returns
            SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newVm(did: String): ProfileViewModel {
        coEvery { profileRepository.getProfile(did) } returns Result.success(makeProfile(did))
        coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns
            Result.success(FeedPage(emptyList(), null, false))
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
            activitySubscriptionRepository = activitySubscriptionRepository,
            blueskyConversationRepository = blueskyConversationRepository,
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

    private fun makeConvo(id: String) =
        BlueskyConvo(
            id = id,
            rev = "1",
            members = emptyList(),
            lastMessage = null,
            unreadCount = 0,
            muted = false,
            status = "accepted",
        )

    @Test
    fun `canShowProfileMessageButton hides button when unauthenticated or blocked`() {
        assertFalse(canShowProfileMessageButton(false, false, false, "all", true))
        assertFalse(canShowProfileMessageButton(true, true, false, "all", true))
        assertFalse(canShowProfileMessageButton(true, false, true, "all", true))
    }

    @Test
    fun `canShowProfileMessageButton enforces incoming chat rules`() {
        assertFalse(canShowProfileMessageButton(true, false, false, "none", true))
        assertFalse(canShowProfileMessageButton(true, false, false, "following", false))
        assertFalse(canShowProfileMessageButton(true, false, false, null, false))
        assertTrue(canShowProfileMessageButton(true, false, false, "following", true))
        assertTrue(canShowProfileMessageButton(true, false, false, null, true))
        assertTrue(canShowProfileMessageButton(true, false, false, "all", false))
    }

    @Test
    fun `openDirectMessage navigates directly to existing convo without creating`() =
        runTest {
            val targetDid = "did:plc:alice"
            coEvery { blueskyConversationRepository.getConvoAvailability(listOf(targetDid)) } returns
                Result.success(ConvoAvailability(canChat = true, existingConvo = makeConvo("convo-existing")))

            val vm = newVm(targetDid)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.openDirectMessage()
            advanceUntilIdle()

            assertEquals(listOf(ProfileEvent.NavigateToChat("convo-existing")), events)
            assertFalse(vm.uiState.value.isStartingChat)
            coVerify(exactly = 0) { blueskyConversationRepository.getOrCreateConversation(any()) }
        }

    @Test
    fun `openDirectMessage creates convo when canChat is true and no existing convo`() =
        runTest {
            val targetDid = "did:plc:alice"
            coEvery { blueskyConversationRepository.getConvoAvailability(listOf(targetDid)) } returns
                Result.success(ConvoAvailability(canChat = true, existingConvo = null))
            coEvery { blueskyConversationRepository.getOrCreateConversation(listOf(targetDid)) } returns
                Result.success(makeConvo("convo-new"))

            val vm = newVm(targetDid)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.openDirectMessage()
            advanceUntilIdle()

            assertEquals(listOf(ProfileEvent.NavigateToChat("convo-new")), events)
            assertFalse(vm.uiState.value.isStartingChat)
            coVerify(exactly = 1) { blueskyConversationRepository.getOrCreateConversation(listOf(targetDid)) }
        }

    @Test
    fun `openDirectMessage emits error when account cannot receive messages`() =
        runTest {
            val targetDid = "did:plc:alice"
            coEvery { blueskyConversationRepository.getConvoAvailability(listOf(targetDid)) } returns
                Result.success(ConvoAvailability(canChat = false, existingConvo = null))

            val vm = newVm(targetDid)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.openDirectMessage()
            advanceUntilIdle()

            assertEquals(1, events.size)
            assertTrue(events.first() is ProfileEvent.Error)
            assertFalse(vm.uiState.value.isStartingChat)
            coVerify(exactly = 0) { blueskyConversationRepository.getOrCreateConversation(any()) }
        }

    @Test
    fun `openDirectMessage ignores repeat taps while lookup is in progress`() =
        runTest {
            val targetDid = "did:plc:alice"
            coEvery { blueskyConversationRepository.getConvoAvailability(listOf(targetDid)) } coAnswers {
                delay(100)
                Result.success(ConvoAvailability(canChat = true, existingConvo = makeConvo("convo-1")))
            }

            val vm = newVm(targetDid)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.openDirectMessage()
            runCurrent()
            assertTrue(vm.uiState.value.isStartingChat)
            vm.openDirectMessage()
            advanceUntilIdle()

            assertEquals(listOf(ProfileEvent.NavigateToChat("convo-1")), events)
            assertFalse(vm.uiState.value.isStartingChat)
            coVerify(exactly = 1) { blueskyConversationRepository.getConvoAvailability(listOf(targetDid)) }
        }
}
