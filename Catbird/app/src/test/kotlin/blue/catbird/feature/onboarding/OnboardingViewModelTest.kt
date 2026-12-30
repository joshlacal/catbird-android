package blue.catbird.feature.onboarding

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackItem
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var searchRepository: SearchRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var starterPackRepository: StarterPackRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var accountManager: AccountManager

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        searchRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        preferencesRepository = mockk(relaxed = true)
        starterPackRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        accountManager = mockk(relaxed = true)
        every { accountManager.currentDid } returns MutableStateFlow("did:plc:active")

        coEvery { preferencesRepository.setInterests(any()) } returns Result.success(Unit)
        coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } returns Result.success(emptyList())
        coEvery { searchRepository.getSuggestedStarterPacks() } returns Result.success(emptyList())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): OnboardingViewModel =
        OnboardingViewModel(
            searchRepository = searchRepository,
            profileRepository = profileRepository,
            preferencesRepository = preferencesRepository,
            starterPackRepository = starterPackRepository,
            settingsRepository = settingsRepository,
            accountManager = accountManager,
        )

    @Test
    fun `leaving interests step persists all interests and loads merged multi-topic accounts`() =
        runTest {
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            val musicUser = ProfileView("did:plc:music", "music.bsky.social", "Music", null, null)
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } returns Result.success(listOf(techUser))
            coEvery { searchRepository.getSuggestedUsersForExplore("music", any()) } returns Result.success(listOf(musicUser, techUser))

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.toggleInterest("music")
            vm.nextStep()
            advanceUntilIdle()

            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, vm.uiState.value.currentStep)
            assertEquals(listOf(techUser, musicUser), vm.uiState.value.suggestedAccounts)
            coVerify { preferencesRepository.setInterests(match { it.toSet() == setOf("tech", "music") }) }
        }

    @Test
    fun `follow and unfollow persists follow URI and reverts on failure`() =
        runTest {
            val did = "did:plc:alice"
            val followUri = "at://did:plc:me/app.bsky.graph.follow/rkey1"
            coEvery { profileRepository.followUser(did) } returns Result.success(followUri)
            coEvery { profileRepository.unfollowUser(followUri) } returns Result.success(Unit)

            val vm = createViewModel()
            vm.toggleFollowUser(did)
            advanceUntilIdle()
            assertTrue(did in vm.uiState.value.followedDids)
            assertEquals(followUri, vm.uiState.value.followRecordUris[did])

            vm.toggleFollowUser(did)
            advanceUntilIdle()
            assertFalse(did in vm.uiState.value.followedDids)
            assertNull(vm.uiState.value.followRecordUris[did])
            coVerify { profileRepository.unfollowUser(followUri) }

            // Network failure reverts optimistic follow and exposes actionError
            coEvery { profileRepository.followUser("did:plc:fail") } returns Result.failure(RuntimeException("offline"))
            vm.toggleFollowUser("did:plc:fail")
            advanceUntilIdle()
            assertFalse("did:plc:fail" in vm.uiState.value.followedDids)
            assertNotNull(vm.uiState.value.actionError)
        }

    @Test
    fun `rapid unfollow while followUser is in flight is ignored until follow settles`() =
        runTest {
            val did = "did:plc:race"
            val deferred = CompletableDeferred<Result<String>>()
            val followUri = "at://did:plc:me/app.bsky.graph.follow/race1"
            coEvery { profileRepository.followUser(did) } coAnswers { deferred.await() }
            coEvery { profileRepository.unfollowUser(followUri) } returns Result.success(Unit)

            val vm = createViewModel()
            vm.toggleFollowUser(did)
            runCurrent()

            assertTrue(did in vm.uiState.value.inFlightFollowDids)
            assertTrue(did in vm.uiState.value.followedDids)

            // Rapid second tap while followUser is still in-flight must be ignored
            vm.toggleFollowUser(did)
            runCurrent()
            assertTrue("Second tap while in-flight must not clear followedDids", did in vm.uiState.value.followedDids)

            // Complete the follow request
            deferred.complete(Result.success(followUri))
            advanceUntilIdle()
            assertFalse(did in vm.uiState.value.inFlightFollowDids)
            assertTrue(did in vm.uiState.value.followedDids)
            assertEquals(followUri, vm.uiState.value.followRecordUris[did])

            // Now a subsequent unfollow cleanly calls unfollowUser with the recorded URI
            vm.toggleFollowUser(did)
            advanceUntilIdle()
            assertFalse(did in vm.uiState.value.followedDids)
            coVerify(exactly = 1) { profileRepository.unfollowUser(followUri) }
        }

    @Test
    fun `following starter pack fetches members, invokes followAll, and marks Added only on success`() =
        runTest {
            val packUri = "at://did:plc:creator/app.bsky.graph.starterpack/p1"
            val listUri = "at://did:plc:creator/app.bsky.graph.list/l1"
            val pack =
                StarterPack(
                    uri = packUri,
                    cid = "cid-p1",
                    name = "Kotlin Devs",
                    description = null,
                    descriptionFacets = null,
                    creator = ListCreator("did:plc:creator", "creator.bsky.social", "Creator", null),
                    listUri = listUri,
                    listItemCount = 2,
                    feeds = emptyList(),
                    joinedAllTimeCount = 42,
                    sampleMembers = emptyList(),
                    createdAt = null,
                    indexedAt = "2026-12-01T00:00:00Z",
                )
            val members =
                listOf(
                    ListMember(
                        did = "did:plc:m1",
                        handle = "m1.bsky.social",
                        displayName = "M1",
                        avatarUrl = null,
                        itemUri = "at://item/1",
                    ),
                    ListMember(
                        did = "did:plc:m2",
                        handle = "m2.bsky.social",
                        displayName = "M2",
                        avatarUrl = null,
                        itemUri = "at://item/2",
                    ),
                )
            coEvery { starterPackRepository.getStarterPack(packUri) } returns Result.success(pack)
            coEvery { starterPackRepository.getAllListMembers(listUri) } returns Result.success(members)
            coEvery {
                starterPackRepository.followAll(listOf("did:plc:m1", "did:plc:m2"), packUri, "cid-p1")
            } returns Result.success(mapOf("did:plc:m1" to "at://f/1", "did:plc:m2" to "at://f/2"))

            val vm = createViewModel()
            vm.toggleFollowStarterPack(packUri)
            advanceUntilIdle()

            assertTrue(packUri in vm.uiState.value.followedStarterPackUris)
            assertFalse(packUri in vm.uiState.value.followingPackUris)
            coVerify { starterPackRepository.followAll(listOf("did:plc:m1", "did:plc:m2"), packUri, "cid-p1") }

            // Failure leaves pack unadded and reports actionError
            val failingUri = "at://did:plc:creator/app.bsky.graph.starterpack/fail"
            coEvery { starterPackRepository.getStarterPack(failingUri) } returns Result.failure(RuntimeException("500"))
            vm.toggleFollowStarterPack(failingUri)
            advanceUntilIdle()
            assertFalse(failingUri in vm.uiState.value.followedStarterPackUris)
            assertNotNull(vm.uiState.value.actionError)
        }

    @Test
    fun `skipOnboarding exits immediately from step 1 and marks completion even if interest save fails`() =
        runTest {
            coEvery { preferencesRepository.setInterests(any()) } returns Result.failure(RuntimeException("timeout"))

            val vm = createViewModel()
            vm.toggleInterest("science")
            vm.skipOnboarding()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isCompleted)
            assertFalse(vm.uiState.value.isSaving)
            verify { settingsRepository.setOnboardingCompleted("did:plc:active", true) }
        }

    @Test
    fun `starter pack load failure surfaces retryable error and recovers on retryCurrentStep`() =
        runTest {
            val packItem =
                StarterPackItem(
                    uri = "at://did:plc:c/app.bsky.graph.starterpack/1",
                    cid = "cid1",
                    name = "Designers",
                    description = "Curated",
                    creatorHandle = "c.bsky.social",
                    creatorDisplayName = "C",
                    sampleAvatarUrls = emptyList(),
                    joinedCount = 5,
                )
            coEvery { searchRepository.getSuggestedStarterPacks() } returnsMany
                listOf(
                    Result.failure(RuntimeException("network down")),
                    Result.success(listOf(packItem)),
                )

            val vm = createViewModel()
            vm.nextStep() // -> SUGGESTED_ACCOUNTS
            advanceUntilIdle()
            vm.nextStep() // -> SUGGESTED_STARTER_PACKS (fails)
            advanceUntilIdle()

            assertEquals(OnboardingStep.SUGGESTED_STARTER_PACKS, vm.uiState.value.currentStep)
            assertNotNull(vm.uiState.value.error)

            vm.retryCurrentStep()
            advanceUntilIdle()
            assertNull(vm.uiState.value.error)
            assertEquals(listOf(packItem), vm.uiState.value.suggestedStarterPacks)
        }

    @Test
    fun `default onboarding interest categories match all 24 canonical Bluesky tags`() {
        val ids = DEFAULT_INTEREST_CATEGORIES.map { it.id }
        val expectedIds =
            listOf(
                "animals",
                "art",
                "books",
                "comedy",
                "comics",
                "culture",
                "dev",
                "education",
                "finance",
                "food",
                "gaming",
                "journalism",
                "movies",
                "music",
                "nature",
                "news",
                "pets",
                "photography",
                "politics",
                "science",
                "sports",
                "tech",
                "tv",
                "writers",
            )
        assertEquals(expectedIds, ids)
        assertFalse("travel" in ids)
    }
}
