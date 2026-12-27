package blue.catbird.feature.settings

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.ListSubscriptionRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.domain.model.ProfilePage
import blue.catbird.feature.moderation.inbox.ModerationInboxRepository
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule
import blue.catbird.petrel.generated.ToolsOzoneInboxGetUnreadCountUnreadCounts
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.LabelerView
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationHomeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private val labelerSubscriptionService = mockk<LabelerSubscriptionService>()
    private val moderationRepository = mockk<ModerationRepository>()
    private val listSubscriptionRepository = mockk<ListSubscriptionRepository>()
    private val moderationInboxRepository = mockk<ModerationInboxRepository>()
    private val accountManager = mockk<AccountManager>()

    private val currentDidFlow = MutableStateFlow<String?>("did:plc:me")

    private val prefsFlow =
        MutableStateFlow(
            PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
                moderationPrefs =
                    ModerationPrefs(
                        adultContentEnabled = false,
                        labels = emptyMap(),
                        labelersPrefs = emptyMap(),
                        labelers = listOf("did:plc:ok", "did:plc:gone", BSKY_MODERATION_DID),
                        mutedWords =
                            listOf(
                                MutedWord("1", "spoilers", setOf(MutedWordTarget.CONTENT), null, null),
                                MutedWord("2", "active-temp", setOf(MutedWordTarget.TAG), null, Instant.now().plusSeconds(3600)),
                                MutedWord("3", "expired", setOf(MutedWordTarget.CONTENT), null, Instant.now().minusSeconds(60)),
                            ),
                        hiddenPosts = emptySet(),
                    ),
                verificationHideBadges = true,
                postInteractionSettings =
                    AppBskyActorDefsPostInteractionSettingsPref(
                        threadgateAllowRules =
                            listOf(
                                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowerRule(
                                    AppBskyFeedThreadgateFollowerRule(),
                                ),
                            ),
                    ),
            ),
        )

    private fun sampleLabeler(did: String) =
        LabelerView(
            uri = "at://$did/app.bsky.labeler.service/self",
            did = did,
            handle = "labeler",
            displayName = "Labeler",
            description = null,
            avatarUrl = null,
            likeCount = 0,
            likeUri = null,
            labelValues = emptyList(),
            definitions = emptyList(),
            reasonTypes = null,
            subjectTypes = null,
            subjectCollections = null,
            isAppLabeler = did == BSKY_MODERATION_DID,
            isRegionallyMandated = false,
        )

    private fun sampleProfile(did: String) =
        ModerationProfile(
            did = did,
            handle = "$did.bsky.social",
            displayName = did,
            avatarUrl = null,
        )

    private fun sampleModList(uri: String) =
        AppList(
            uri = uri,
            cid = "bafy$uri",
            name = "Mod list",
            purpose = ListPurpose.MOD_LIST,
            description = null,
            avatarUrl = null,
            creator =
                ListCreator(
                    did = "did:plc:creator",
                    handle = "creator.bsky.social",
                    displayName = "Creator",
                    avatarUrl = null,
                ),
            memberCount = 10,
            indexedAt = "2026-01-01T00:00:00Z",
        )

    private val labelersFlow = MutableStateFlow(listOf(sampleLabeler("did:plc:ok")))

    private lateinit var viewModel: ModerationHomeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns prefsFlow
        every { labelerSubscriptionService.myLabelers } returns labelersFlow
        every { accountManager.currentDid } returns currentDidFlow
        coEvery { moderationInboxRepository.counts("did:plc:me") } returns
            ToolsOzoneInboxGetUnreadCountUnreadCounts(
                total = 3L,
                reports = 1L,
                subjects = 1L,
                accountStatus = 1,
            )
        coEvery { listSubscriptionRepository.getSubscribedModLists() } returns
            Result.success(listOf(sampleModList("at://1"), sampleModList("at://2")))
        coEvery { moderationRepository.getMutedAccounts(null) } returns
            Result.success(ProfilePage(profiles = listOf(sampleProfile("m1"), sampleProfile("m2")), cursor = null))
        coEvery { moderationRepository.getBlockedAccounts(null) } returns
            Result.success(ProfilePage(profiles = listOf(sampleProfile("b1")), cursor = "next-page"))
        viewModel =
            ModerationHomeViewModel(
                preferencesRepository = preferencesRepository,
                labelerSubscriptionService = labelerSubscriptionService,
                moderationRepository = moderationRepository,
                listSubscriptionRepository = listSubscriptionRepository,
                moderationInboxRepository = moderationInboxRepository,
                accountManager = accountManager,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `unavailable labelers computed from prefs minus fetched minus mandated`() =
        runTest {
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect() }
            testDispatcher.scheduler.advanceUntilIdle()
            val state = viewModel.uiState.value

            assertFalse(state.isLoading)
            assertEquals(listOf("did:plc:gone"), state.unavailableLabelerDids)
        }

    @Test
    fun `populates cached preference summaries immediately and hydrates async counts`() =
        runTest {
            val inboxGate = CompletableDeferred<ToolsOzoneInboxGetUnreadCountUnreadCounts>()
            coEvery { moderationInboxRepository.counts("did:plc:me") } coAnswers { inboxGate.await() }

            val vm =
                ModerationHomeViewModel(
                    preferencesRepository = preferencesRepository,
                    labelerSubscriptionService = labelerSubscriptionService,
                    moderationRepository = moderationRepository,
                    listSubscriptionRepository = listSubscriptionRepository,
                    moderationInboxRepository = moderationInboxRepository,
                    accountManager = accountManager,
                )

            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            testDispatcher.scheduler.runCurrent()

            // Initial render must not block on slow network fetch; cached prefs are already populated.
            val initial = vm.uiState.value
            assertFalse(initial.isLoading)
            assertEquals("Followers", initial.interactionDefaultsSummary)
            assertEquals(2, initial.activeMutedWordsCount)
            assertTrue(initial.verificationBadgesHidden)
            assertNull(initial.moderationInboxUnreadCount)

            // Complete slow network fetch and verify async counts hydrate.
            inboxGate.complete(ToolsOzoneInboxGetUnreadCountUnreadCounts(total = 3L, reports = 1L, subjects = 1L, accountStatus = 1))
            testDispatcher.scheduler.advanceUntilIdle()

            val hydrated = vm.uiState.value
            assertEquals(3, hydrated.moderationInboxUnreadCount)
            assertEquals(2, hydrated.subscribedModListsCount)
            assertEquals(2, hydrated.mutedAccountsCount)
            assertFalse(hydrated.mutedAccountsHasMore)
            assertEquals(1, hydrated.blockedAccountsCount)
            assertTrue(hydrated.blockedAccountsHasMore)
        }

    @Test
    fun `refreshAsyncCounts re-hydrates updated counts and account switch cancels in-flight fetch`() =
        runTest {
            val firstDidGate = CompletableDeferred<ToolsOzoneInboxGetUnreadCountUnreadCounts>()
            coEvery { moderationInboxRepository.counts("did:plc:me") } coAnswers { firstDidGate.await() }
            coEvery { moderationInboxRepository.counts("did:plc:other") } returns
                ToolsOzoneInboxGetUnreadCountUnreadCounts(total = 7L, reports = 4L, subjects = 2L, accountStatus = 1)

            val vm =
                ModerationHomeViewModel(
                    preferencesRepository = preferencesRepository,
                    labelerSubscriptionService = labelerSubscriptionService,
                    moderationRepository = moderationRepository,
                    listSubscriptionRepository = listSubscriptionRepository,
                    moderationInboxRepository = moderationInboxRepository,
                    accountManager = accountManager,
                )

            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            testDispatcher.scheduler.runCurrent()

            // Switch accounts while first hydration is suspended: in-flight fetch must cancel cleanly.
            currentDidFlow.value = "did:plc:other"
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(7, vm.uiState.value.moderationInboxUnreadCount)

            // Returning to screen calls refreshAsyncCounts() and picks up updated counts.
            coEvery { moderationInboxRepository.counts("did:plc:other") } returns
                ToolsOzoneInboxGetUnreadCountUnreadCounts(total = 1L, reports = 1L, subjects = 0L, accountStatus = 0)
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(ProfilePage(profiles = listOf(sampleProfile("m1")), cursor = null))

            vm.refreshAsyncCounts()
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(1, vm.uiState.value.moderationInboxUnreadCount)
            assertEquals(1, vm.uiState.value.mutedAccountsCount)
        }
}
