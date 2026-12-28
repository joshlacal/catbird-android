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
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPage
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.LabelerDetails
import blue.catbird.domain.model.ProfileAssociated
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.SearchResults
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
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.UnknownHostException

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
    private val activitySubscriptionRepository: ActivitySubscriptionRepository = mockk()
    private val blueskyConversationRepository: BlueskyConversationRepository = mockk(relaxed = true)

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

    @Test
    fun `labeler profile puts Labels first and hides Media and Videos`() {
        val p =
            makeProfile("did:plc:labeler").copy(
                associated =
                    ProfileAssociated(
                        listsCount = 3,
                        feedgensCount = 0,
                        starterPacksCount = 1,
                        isLabeler = true,
                        chatAllowIncoming = null,
                        allowSubscriptions = null,
                    ),
            )
        val tabs = profileTabs(p, isMe = false, hasSession = true)
        assertEquals(ProfileTab.LABELS, tabs.first())
        assertFalse(ProfileTab.MEDIA in tabs)
        assertFalse(ProfileTab.VIDEOS in tabs)
        assertTrue(ProfileTab.LISTS in tabs) // 3 lists - 1 starterpack = 2 > 0
    }

    @Test
    fun `own profile shows Likes tab and Feeds tab`() {
        val p =
            makeProfile("did:plc:me").copy(
                associated = ProfileAssociated(listsCount = 0, feedgensCount = 0, starterPacksCount = 0),
            )
        val tabs = profileTabs(p, isMe = true, hasSession = true)
        assertTrue(ProfileTab.LIKES in tabs)
        assertTrue(ProfileTab.FEEDS in tabs)
        assertTrue(ProfileTab.STARTER_PACKS in tabs)
    }

    @Test
    fun `other user profile without feeds hides Feeds and Likes tabs`() {
        val p =
            makeProfile("did:plc:other").copy(
                associated = ProfileAssociated(listsCount = 0, feedgensCount = 0, starterPacksCount = 0),
            )
        val tabs = profileTabs(p, isMe = false, hasSession = true)
        assertFalse(ProfileTab.LIKES in tabs)
        assertFalse(ProfileTab.FEEDS in tabs)
        assertFalse(ProfileTab.STARTER_PACKS in tabs)
    }

    @Test
    fun `profile shadow updates flip viewer following state dynamically`() =
        runTest {
            val did = "did:plc:target"
            val profile = makeProfile(did).copy(viewer = ProfileViewerState(following = null))

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(profile)
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns Result.success(FeedPage(emptyList(), null, false))

            val vm =
                ProfileViewModel(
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

            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()
            assertFalse(
                vm.uiState.value.profile
                    ?.isFollowing ?: true,
            )

            // Shadow update external to ViewModel
            profileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Set("at://did:plc:me/app.bsky.graph.follow/1")) }
            advanceUntilIdle()

            assertTrue(
                vm.uiState.value.profile
                    ?.isFollowing ?: false,
            )
        }

    // --- Stitch insight 6c12009a: profile + first posts page in one parallel round trip ---

    private fun newVm(actor: String) =
        ProfileViewModel(
            savedStateHandle = SavedStateHandle(mapOf("did" to actor)),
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

    @Test
    fun `handle route fetches profile and posts in parallel without resolving the handle`() =
        runTest {
            val handle = "alice.bsky.social"
            val did = "did:plc:alice"
            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            var inFlight = 0
            var maxInFlight = 0
            coEvery { profileRepository.getProfile(handle) } coAnswers {
                inFlight++
                maxInFlight = maxOf(maxInFlight, inFlight)
                kotlinx.coroutines.delay(100)
                inFlight--
                Result.success(makeProfile(did))
            }
            coEvery { profileRepository.getAuthorFeed(handle, any(), null, true) } coAnswers {
                inFlight++
                maxInFlight = maxOf(maxInFlight, inFlight)
                kotlinx.coroutines.delay(100)
                inFlight--
                Result.success(FeedPage(emptyList(), "c1", true))
            }

            val start = currentTime
            val vm = newVm(handle)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertEquals(2, maxInFlight)
            assertEquals(100L, currentTime - start) // one round trip, not 2-3 sequential ones
            coVerify(exactly = 0) { profileRepository.resolveHandle(any()) }
            assertEquals(
                did,
                vm.uiState.value.profile
                    ?.did,
            )
            assertEquals(ProfileTab.POSTS, vm.uiState.value.selectedTab)
            assertEquals(true, vm.uiState.value.tabHasMore[ProfileTab.POSTS])
            assertEquals(false, vm.uiState.value.tabLoadStates[ProfileTab.POSTS])
        }

    @Test
    fun `posts failure does not affect the profile result`() =
        runTest {
            val did = "did:plc:blocked"
            coEvery { profileRepository.getProfile(did) } returns Result.success(makeProfile(did))
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns Result.failure(IllegalStateException("blocked"))

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertEquals(
                did,
                vm.uiState.value.profile
                    ?.did,
            )
            assertEquals(null, vm.uiState.value.error)
            assertEquals(false, vm.uiState.value.tabLoadStates[ProfileTab.POSTS])
        }

    @Test
    fun `unresolvable handle still reports a resolve error`() =
        runTest {
            val handle = "nobody.invalid"
            coEvery { profileRepository.getProfile(handle) } returns Result.failure(IllegalStateException("HTTP 400"))
            coEvery { profileRepository.resolveHandle(handle) } returns Result.failure(IllegalStateException("no"))
            coEvery { profileRepository.getAuthorFeed(any(), any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, true))

            val vm = newVm(handle)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isResolveError)
            assertEquals("Could not resolve handle: $handle", vm.uiState.value.error)
            assertEquals(false, vm.uiState.value.tabLoadStates[ProfileTab.POSTS])
            assertEquals(null, vm.uiState.value.tabHasMore[ProfileTab.POSTS]) // speculative page dropped
        }

    @Test
    fun `stale posts page from a superseded load is dropped`() =
        runTest {
            val did = "did:plc:target"
            coEvery { profileRepository.getProfile(did) } returns Result.success(makeProfile(did))
            var call = 0
            coEvery { profileRepository.getAuthorFeed(did, any(), null, true) } coAnswers {
                call++
                if (call == 1) {
                    kotlinx.coroutines.delay(500)
                    Result.success(FeedPage(emptyList(), "stale", true))
                } else {
                    kotlinx.coroutines.delay(10)
                    Result.success(FeedPage(emptyList(), null, false))
                }
            }

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            testScheduler.advanceTimeBy(50)
            vm.loadProfile() // reload while the first posts request is still in flight
            advanceUntilIdle()

            assertEquals(2, call)
            assertEquals(false, vm.uiState.value.tabHasMore[ProfileTab.POSTS])
            assertEquals(false, vm.uiState.value.tabLoadStates[ProfileTab.POSTS])
        }

    @Test
    fun `labeler profile drops speculative posts and opens Labels`() =
        runTest {
            val did = "did:plc:labeler"
            val labeler = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            coEvery { profileRepository.getProfile(did) } returns Result.success(labeler)
            coEvery { labelerRepository.getLabelerDetails(did) } returns Result.failure(IllegalStateException("n/a"))
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } coAnswers {
                kotlinx.coroutines.delay(1_000)
                Result.success(FeedPage(emptyList(), "c", true))
            }

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertEquals(ProfileTab.LABELS, vm.uiState.value.selectedTab)
            assertEquals(null, vm.uiState.value.tabHasMore[ProfileTab.POSTS])
            assertEquals(false, vm.uiState.value.tabLoadStates[ProfileTab.POSTS])
        }

    // --- Stitch insight 5aa4e36d: activity subscriptions ---

    @Test
    fun `activity subscription eligibility follows the account declaration`() {
        val following = makeProfile("did:plc:x").copy(viewer = ProfileViewerState(following = "at://f"))
        val notFollowing = makeProfile("did:plc:x")
        val mutual = following.copy(viewer = following.viewer.copy(followedBy = "at://fb"))

        fun allow(
            p: ProfileDetailed,
            v: String?,
        ) = p.copy(associated = ProfileAssociated(allowSubscriptions = v))

        assertTrue(canSubscribeToActivity(allow(following, null), isMe = false, hasSession = true))
        assertTrue(canSubscribeToActivity(allow(following, "followers"), isMe = false, hasSession = true))
        assertFalse(canSubscribeToActivity(allow(notFollowing, "followers"), isMe = false, hasSession = true))
        assertFalse(canSubscribeToActivity(allow(following, "mutuals"), isMe = false, hasSession = true))
        assertTrue(canSubscribeToActivity(allow(mutual, "mutuals"), isMe = false, hasSession = true))
        assertFalse(canSubscribeToActivity(allow(mutual, "none"), isMe = false, hasSession = true))
        assertFalse("own profile", canSubscribeToActivity(following, isMe = true, hasSession = true))
        assertFalse("signed out", canSubscribeToActivity(following, isMe = false, hasSession = false))
        assertFalse(
            "blocked",
            canSubscribeToActivity(following.copy(viewer = following.viewer.copy(blocking = "at://b")), isMe = false, hasSession = true),
        )
    }

    private fun subscribableVm(did: String): ProfileViewModel {
        every { sessionManager.getSession() } returns SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
        val profile = makeProfile(did).copy(viewer = ProfileViewerState(following = "at://f"))
        coEvery { profileRepository.getProfile(did) } returns Result.success(profile)
        coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns Result.success(FeedPage(emptyList(), null, false))
        return newVm(did)
    }

    @Test
    fun `saving an activity subscription updates the profile viewer state`() =
        runTest {
            val did = "did:plc:creator"
            val sub = ActivitySubscription(post = true, reply = false)
            coEvery { activitySubscriptionRepository.setSubscription(did, sub) } returns Result.success(sub)
            val vm = subscribableVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()
            assertTrue(vm.uiState.value.canSubscribeToActivity)

            vm.setActivitySubscription(sub)
            advanceUntilIdle()

            assertEquals(
                sub,
                vm.uiState.value.profile
                    ?.viewer
                    ?.activitySubscription,
            )
            coVerify(exactly = 1) { activitySubscriptionRepository.setSubscription(did, sub) }
        }

    @Test
    fun `failed activity subscription save rolls back`() =
        runTest {
            val did = "did:plc:creator2"
            val sub = ActivitySubscription(post = true, reply = true)
            coEvery { activitySubscriptionRepository.setSubscription(did, sub) } returns Result.failure(IllegalStateException("500"))
            val vm = subscribableVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.setActivitySubscription(sub)
            advanceUntilIdle()

            assertEquals(
                null,
                vm.uiState.value.profile
                    ?.viewer
                    ?.activitySubscription,
            )
        }

    @Test
    fun `automated-funnel profile callout shows for unfollowed labeled account and hides on follow`() =
        runTest {
            val did = "did:plc:expostoo"
            val label =
                LabelValue(
                    value = "automated-funnel",
                    src = "did:web:intel.catbird.blue",
                    uri = did,
                    cts = "2026-12-13T12:00:00Z",
                )
            val profile =
                makeProfile(did).copy(
                    viewer = ProfileViewerState(following = null),
                    labels = listOf("automated-funnel"),
                    labelValues = listOf(label),
                )

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(profile)
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.showAutomatedFunnelCallout)

            // Viewer follows account -> callout disappears immediately
            profileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Set("at://did:plc:me/app.bsky.graph.follow/1")) }
            advanceUntilIdle()
            assertFalse(vm.uiState.value.showAutomatedFunnelCallout)

            // Viewer unfollows account -> callout returns
            profileShadowManager.update(did) { it.copy(followingUri = ShadowUri.Cleared) }
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showAutomatedFunnelCallout)
        }

    @Test
    fun `automated-funnel profile callout stays hidden on own profile and for negated labels`() =
        runTest {
            val myDid = "did:plc:me"
            val ownLabeled =
                makeProfile(myDid).copy(
                    labels = listOf("automated-funnel"),
                    labelValues =
                        listOf(
                            LabelValue(
                                value = "automated-funnel",
                                src = "did:web:intel.catbird.blue",
                                uri = myDid,
                                cts = "2026-12-13T12:00:00Z",
                            ),
                        ),
                )
            every { sessionManager.getSession() } returns
                SessionData(did = myDid, email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(myDid) } returns Result.success(ownLabeled)
            coEvery { profileRepository.getAuthorFeed(myDid, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val ownVm = newVm(myDid)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { ownVm.uiState.collect() }
            advanceUntilIdle()
            assertFalse(ownVm.uiState.value.showAutomatedFunnelCallout)

            val otherDid = "did:plc:negated"
            val negatedProfile =
                makeProfile(otherDid).copy(
                    labelValues =
                        listOf(
                            LabelValue(
                                value = "automated-funnel",
                                src = "did:web:intel.catbird.blue",
                                uri = otherDid,
                                cts = "2026-12-13T12:00:00Z",
                            ),
                            LabelValue(
                                value = "automated-funnel",
                                src = "did:web:intel.catbird.blue",
                                uri = otherDid,
                                cts = "2026-12-13T13:00:00Z",
                                neg = true,
                            ),
                        ),
                )
            coEvery { profileRepository.getProfile(otherDid) } returns Result.success(negatedProfile)
            coEvery { profileRepository.getAuthorFeed(otherDid, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val negatedVm = newVm(otherDid)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { negatedVm.uiState.collect() }
            advanceUntilIdle()
            assertFalse(negatedVm.uiState.value.showAutomatedFunnelCallout)
        }

    @Test
    fun `retryLoadLabeler reloads labeler details without toggling subscription`() =
        runTest {
            val labelerDid = "did:plc:labeler1"
            val labelerProfile =
                makeProfile(labelerDid).copy(
                    associated = ProfileAssociated(isLabeler = true),
                )
            val labelerDetails =
                blue.catbird.domain.model.LabelerDetails(
                    uri = "at://$labelerDid/app.bsky.labeler.service/self",
                    cid = "bafyreilabeler1",
                    did = labelerDid,
                    likeCount = 10,
                    likedByViewer = null,
                    labelValues = emptyList(),
                )
            coEvery { profileRepository.getProfile(labelerDid) } returns Result.success(labelerProfile)
            coEvery { profileRepository.getAuthorFeed(labelerDid, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))
            coEvery { labelerRepository.getLabelerDetails(labelerDid) } returnsMany
                listOf(
                    Result.failure(java.net.SocketTimeoutException("timeout")),
                    Result.success(labelerDetails),
                )

            val vm = newVm(labelerDid)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertEquals(
                blue.catbird.domain.error.UiError.Kind.TIMEOUT,
                vm.uiState.value.labelerError
                    ?.kind,
            )

            vm.retryLoadLabeler()
            advanceUntilIdle()

            assertEquals(null, vm.uiState.value.labelerError)
            assertEquals(labelerDetails, vm.uiState.value.labelerDetails)
            coVerify(exactly = 2) { labelerRepository.getLabelerDetails(labelerDid) }
            coVerify(exactly = 0) { preferencesRepository.addLabeler(any()) }
            coVerify(exactly = 0) { preferencesRepository.removeLabeler(any()) }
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
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileRefreshAndLabelerLikeTest {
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
    fun setup() {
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
        every { moderationEngine.moderateProfile(any()) } returns
            blue.catbird.services.moderation
                .ModerationDecision(emptyList(), false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newVm(actor: String) =
        ProfileViewModel(
            savedStateHandle = SavedStateHandle(mapOf("did" to actor)),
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

    @Test
    fun `refresh preserves active tab reloads active tab and clears isRefreshing`() =
        runTest {
            val did = "did:plc:alice"
            val initialProfile = makeProfile(did).copy(displayName = "Alice")
            val refreshedProfile = initialProfile.copy(displayName = "Alice Updated")

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            var profileCalls = 0
            coEvery { profileRepository.getProfile(did) } coAnswers {
                profileCalls++
                kotlinx.coroutines.delay(50)
                Result.success(if (profileCalls == 1) initialProfile else refreshedProfile)
            }
            coEvery { profileRepository.getAuthorFeed(did, ProfileTab.POSTS.filter, any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))
            coEvery { profileRepository.getAuthorFeed(did, ProfileTab.REPLIES.filter, any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.selectTab(ProfileTab.REPLIES)
            advanceUntilIdle()
            assertEquals(ProfileTab.REPLIES, vm.uiState.value.selectedTab)

            vm.refresh()
            testScheduler.advanceTimeBy(10)
            assertTrue(vm.uiState.value.isRefreshing)

            advanceUntilIdle()
            assertFalse(vm.uiState.value.isRefreshing)
            assertEquals(ProfileTab.REPLIES, vm.uiState.value.selectedTab)
            assertEquals(
                "Alice Updated",
                vm.uiState.value.profile
                    ?.displayName,
            )
            coVerify(exactly = 2) { profileRepository.getProfile(did) }
            coVerify(exactly = 1) { profileRepository.getAuthorFeed(did, ProfileTab.POSTS.filter, any(), any()) }
            coVerify(exactly = 2) { profileRepository.getAuthorFeed(did, ProfileTab.REPLIES.filter, null, false) }
        }

    @Test
    fun `refresh on labeler profile reloads labeler details and active tab`() =
        runTest {
            val did = "did:plc:labeler"
            val labelerProfile = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            val initialDetails = makeLabelerDetails(did, likeCount = 5, likedByViewer = null)
            val refreshedDetails = makeLabelerDetails(did, likeCount = 7, likedByViewer = "at://did:plc:me/app.bsky.feed.like/1")

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(labelerProfile)
            var currentDetails = initialDetails
            var detailsCalls = 0
            coEvery { labelerRepository.getLabelerDetails(did) } coAnswers {
                detailsCalls++
                Result.success(currentDetails)
            }
            coEvery { profileRepository.getAuthorFeed(did, ProfileTab.POSTS.filter, any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()
            assertEquals(ProfileTab.LABELS, vm.uiState.value.selectedTab)
            assertEquals(5, vm.uiState.value.labelerLikeCount)

            val callsBeforeRefresh = detailsCalls
            currentDetails = refreshedDetails
            vm.refresh()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isRefreshing)
            assertEquals(ProfileTab.LABELS, vm.uiState.value.selectedTab)
            assertEquals(7, vm.uiState.value.labelerLikeCount)
            assertTrue(vm.uiState.value.labelerLikedByViewer)
            assertEquals(callsBeforeRefresh + 1, detailsCalls)
        }

    @Test
    fun `refresh failure clears isRefreshing preserves profile and emits error`() =
        runTest {
            val did = "did:plc:offline"
            val initialProfile = makeProfile(did).copy(displayName = "Cached User")

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            var calls = 0
            coEvery { profileRepository.getProfile(did) } coAnswers {
                calls++
                if (calls == 1) {
                    Result.success(initialProfile)
                } else {
                    Result.failure(IllegalStateException("Network unavailable"))
                }
            }
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val vm = newVm(did)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.refresh()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isRefreshing)
            assertEquals(
                "Cached User",
                vm.uiState.value.profile
                    ?.displayName,
            )
            assertEquals(null, vm.uiState.value.error)
            assertEquals(1, events.size)
            assertTrue(events.first() is ProfileEvent.Error)
            assertEquals(
                "We couldn't refresh this profile right now. Please try again.",
                (events.first() as ProfileEvent.Error).message,
            )
        }

    @Test
    fun `toggleLabelerLike persists like URI and ignores duplicate taps while pending`() =
        runTest {
            val did = "did:plc:labeler"
            val labelerProfile = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            val details = makeLabelerDetails(did, likeCount = 10, likedByViewer = null)
            val serverLikeUri = "at://did:plc:me/app.bsky.feed.like/abc123"

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(labelerProfile)
            coEvery { labelerRepository.getLabelerDetails(did) } returns Result.success(details)
            coEvery { labelerRepository.likeLabeler(details.uri, details.cid) } coAnswers {
                kotlinx.coroutines.delay(100)
                Result.success(serverLikeUri)
            }

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            // First tap applies optimistic pending state
            vm.toggleLabelerLike()
            testScheduler.advanceTimeBy(10)
            assertEquals(
                "pending",
                vm.uiState.value.labelerDetails
                    ?.likedByViewer,
            )
            assertEquals(11, vm.uiState.value.labelerLikeCount)
            assertTrue(vm.uiState.value.labelerLikedByViewer)

            // Duplicate tap while pending is ignored
            vm.toggleLabelerLike()
            testScheduler.advanceTimeBy(10)
            assertEquals(
                "pending",
                vm.uiState.value.labelerDetails
                    ?.likedByViewer,
            )
            assertEquals(11, vm.uiState.value.labelerLikeCount)

            advanceUntilIdle()

            assertEquals(
                serverLikeUri,
                vm.uiState.value.labelerDetails
                    ?.likedByViewer,
            )
            assertEquals(11, vm.uiState.value.labelerLikeCount)
            coVerify(exactly = 1) { labelerRepository.likeLabeler(details.uri, details.cid) }
        }

    @Test
    fun `toggleLabelerLike unlikes persisted labeler like`() =
        runTest {
            val did = "did:plc:labeler"
            val existingLikeUri = "at://did:plc:me/app.bsky.feed.like/existing"
            val labelerProfile = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            val details = makeLabelerDetails(did, likeCount = 11, likedByViewer = existingLikeUri)

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(labelerProfile)
            coEvery { labelerRepository.getLabelerDetails(did) } returns Result.success(details)
            coEvery { labelerRepository.unlikeLabeler(existingLikeUri) } returns Result.success(Unit)

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.toggleLabelerLike()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.labelerLikedByViewer)
            assertEquals(
                null,
                vm.uiState.value.labelerDetails
                    ?.likedByViewer,
            )
            assertEquals(10, vm.uiState.value.labelerLikeCount)
            coVerify(exactly = 1) { labelerRepository.unlikeLabeler(existingLikeUri) }
        }

    @Test
    fun `toggleLabelerLike rolls back and emits error on like failure`() =
        runTest {
            val did = "did:plc:labeler"
            val labelerProfile = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            val details = makeLabelerDetails(did, likeCount = 10, likedByViewer = null)

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(labelerProfile)
            coEvery { labelerRepository.getLabelerDetails(did) } returns Result.success(details)
            coEvery { labelerRepository.likeLabeler(details.uri, details.cid) } returns
                Result.failure(IllegalStateException("500"))

            val vm = newVm(did)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.toggleLabelerLike()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.labelerLikedByViewer)
            assertEquals(
                null,
                vm.uiState.value.labelerDetails
                    ?.likedByViewer,
            )
            assertEquals(10, vm.uiState.value.labelerLikeCount)
            assertTrue(events.any { it is ProfileEvent.Error })
        }

    @Test
    fun `toggleLabelerLike rolls back and emits error on unlike failure`() =
        runTest {
            val did = "did:plc:labeler"
            val existingLikeUri = "at://did:plc:me/app.bsky.feed.like/existing"
            val labelerProfile = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            val details = makeLabelerDetails(did, likeCount = 11, likedByViewer = existingLikeUri)

            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(labelerProfile)
            coEvery { labelerRepository.getLabelerDetails(did) } returns Result.success(details)
            coEvery { labelerRepository.unlikeLabeler(existingLikeUri) } returns
                Result.failure(IllegalStateException("500"))

            val vm = newVm(did)
            val events = mutableListOf<ProfileEvent>()
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }
            advanceUntilIdle()

            vm.toggleLabelerLike()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.labelerLikedByViewer)
            assertEquals(
                existingLikeUri,
                vm.uiState.value.labelerDetails
                    ?.likedByViewer,
            )
            assertEquals(11, vm.uiState.value.labelerLikeCount)
            assertTrue(events.any { it is ProfileEvent.Error })
        }

    @Test
    fun `toggleLabelerLike does nothing without an active session`() =
        runTest {
            val did = "did:plc:labeler"
            val labelerProfile = makeProfile(did).copy(associated = ProfileAssociated(isLabeler = true))
            val details = makeLabelerDetails(did, likeCount = 10, likedByViewer = null)

            every { sessionManager.getSession() } returns null
            coEvery { profileRepository.getProfile(did) } returns Result.success(labelerProfile)
            coEvery { labelerRepository.getLabelerDetails(did) } returns Result.success(details)

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.toggleLabelerLike()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.labelerLikedByViewer)
            assertEquals(10, vm.uiState.value.labelerLikeCount)
            coVerify(exactly = 0) { labelerRepository.likeLabeler(any(), any()) }
            coVerify(exactly = 0) { labelerRepository.unlikeLabeler(any()) }
        }

    private fun makeLabelerDetails(
        did: String,
        likeCount: Int,
        likedByViewer: String?,
    ) = LabelerDetails(
        did = did,
        uri = "at://$did/app.bsky.labeler.service/self",
        cid = "bafyreilabelercid123",
        likeCount = likeCount,
        likedByViewer = likedByViewer,
        labelValues = emptyList(),
    )

    @Test
    fun `profile load failure maps through UiErrorMapper without leaking raw exception and recovers on refresh`() =
        runTest {
            val did = "did:plc:error-target"
            val profile = makeProfile(did)
            val rawException = UnknownHostException("Unable to resolve host bsky.social token=xyz")
            val expected = UiErrorMapper.map(rawException)
            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returnsMany
                listOf(
                    Result.failure(rawException),
                    Result.success(profile),
                )
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            val error = vm.uiState.value.error
            assertNotNull(error)
            assertEquals(expected.message, error)
            assertEquals(expected.title, vm.uiState.value.errorTitle)
            assertFalse(error!!.contains("UnknownHostException"))
            assertFalse(error.contains("token=xyz"))

            vm.loadProfile()
            advanceUntilIdle()

            val recovered = vm.uiState.value
            assertNull(recovered.error)
            assertEquals(did, recovered.profile?.did)
        }

    @Test
    fun `profile tab load failure surfaces tabError instead of silent empty state and recovers on retryTab`() =
        runTest {
            val did = "did:plc:tab-error"
            val profile =
                makeProfile(did).copy(
                    associated = ProfileAssociated(feedgensCount = 2),
                )
            every { sessionManager.getSession() } returns
                SessionData(did = "did:plc:me", email = "me@example.com", handle = "me.bsky.social")
            coEvery { profileRepository.getProfile(did) } returns Result.success(profile)
            coEvery { profileRepository.getAuthorFeed(did, any(), any(), any()) } returns
                Result.success(FeedPage(emptyList(), null, false))
            coEvery { profileRepository.getActorFeeds(did, any()) } returnsMany
                listOf(
                    Result.failure(UnknownHostException("dns failure secret-endpoint")),
                    Result.success(SearchResults<FeedGenerator>(emptyList(), null, false)),
                )

            val vm = newVm(did)
            backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.selectTab(ProfileTab.FEEDS)
            advanceUntilIdle()

            val tabError = vm.uiState.value.currentTabError
            assertNotNull(tabError)
            assertEquals(UiError.Kind.OFFLINE, tabError!!.kind)
            assertFalse(tabError.message.contains("secret-endpoint"))

            vm.retryTab(ProfileTab.FEEDS)
            advanceUntilIdle()

            assertNull(vm.uiState.value.currentTabError)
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
}
