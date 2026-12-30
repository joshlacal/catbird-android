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
import blue.catbird.domain.model.SearchResults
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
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
import java.util.concurrent.atomic.AtomicInteger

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
    fun `parallel explore suggestions preserve first-seen deduplication order regardless of completion timing`() =
        runTest(testDispatcher) {
            val sharedFromNews = ProfileView("did:plc:shared", "shared.bsky.social", "From News", null, null)
            val sharedFromTech = ProfileView("did:plc:shared", "shared.bsky.social", "From Tech", null, null)
            val newsOnly = ProfileView("did:plc:news", "news.bsky.social", "News", null, null)
            val techOnly = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)

            coEvery { searchRepository.getSuggestedUsersForExplore("news", any()) } coAnswers {
                delay(150)
                Result.success(listOf(newsOnly, sharedFromNews))
            }
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } coAnswers {
                delay(10)
                Result.success(listOf(sharedFromTech, techOnly))
            }

            val vm = createViewModel()
            vm.toggleInterest("news")
            vm.toggleInterest("tech")
            vm.nextStep()
            advanceUntilIdle()

            assertEquals(listOf(newsOnly, sharedFromNews, techOnly), vm.uiState.value.suggestedAccounts)
            assertFalse(vm.uiState.value.isLoading)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `partial failure across parallel categories displays successful accounts without error`() =
        runTest(testDispatcher) {
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            val artUser = ProfileView("did:plc:art", "art.bsky.social", "Art", null, null)

            coEvery { searchRepository.getSuggestedUsersForExplore("news", any()) } returns
                Result.failure(RuntimeException("timeout"))
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } returns
                Result.success(listOf(techUser))
            coEvery { searchRepository.getSuggestedUsersForExplore("art", any()) } returns
                Result.success(listOf(artUser))

            val vm = createViewModel()
            vm.toggleInterest("news")
            vm.toggleInterest("tech")
            vm.toggleInterest("art")
            vm.nextStep()
            advanceUntilIdle()

            assertEquals(listOf(techUser, artUser), vm.uiState.value.suggestedAccounts)
            assertFalse(vm.uiState.value.isLoading)
            assertNull(vm.uiState.value.error)
        }

    @Test
    fun `total failure across all parallel categories reports mapped error`() =
        runTest(testDispatcher) {
            coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } returns
                Result.failure(RuntimeException("network unavailable"))

            val vm = createViewModel()
            vm.toggleInterest("news")
            vm.toggleInterest("tech")
            vm.nextStep()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.suggestedAccounts.isEmpty())
            assertFalse(state.isLoading)
            assertNotNull(state.error)
        }

    @Test
    fun `empty interest selection runs single null-category explore call without fallback search`() =
        runTest(testDispatcher) {
            val generalUser = ProfileView("did:plc:general", "general.bsky.social", "General", null, null)
            coEvery { searchRepository.getSuggestedUsersForExplore(null, 15) } returns
                Result.success(listOf(generalUser))

            val vm = createViewModel()
            vm.nextStep()
            advanceUntilIdle()

            assertEquals(listOf(generalUser), vm.uiState.value.suggestedAccounts)
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore(null, 15) }
            coVerify(exactly = 0) { searchRepository.searchActors(any(), any()) }
        }

    @Test
    fun `fallback actor search runs top 3 interests in parallel and preserves deduplication order`() =
        runTest(testDispatcher) {
            val sharedFromFirst = ProfileView("did:plc:shared", "shared.bsky.social", "First", null, null)
            val sharedFromSecond = ProfileView("did:plc:shared", "shared.bsky.social", "Second", null, null)
            val thirdUser = ProfileView("did:plc:third", "third.bsky.social", "Third", null, null)

            coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } returns Result.success(emptyList())
            coEvery { searchRepository.searchActors("news", any()) } coAnswers {
                delay(100)
                Result.success(SearchResults(items = listOf(sharedFromFirst), cursor = null, hasMore = false))
            }
            coEvery { searchRepository.searchActors("tech", any()) } coAnswers {
                delay(100)
                Result.success(SearchResults(items = listOf(sharedFromSecond), cursor = null, hasMore = false))
            }
            coEvery { searchRepository.searchActors("gaming", any()) } coAnswers {
                delay(100)
                Result.success(SearchResults(items = listOf(thirdUser), cursor = null, hasMore = false))
            }

            val vm = createViewModel()
            vm.toggleInterest("news")
            vm.toggleInterest("tech")
            vm.toggleInterest("gaming")
            vm.toggleInterest("art")

            val startTime = currentTime
            vm.nextStep()
            advanceUntilIdle()
            val elapsedMs = currentTime - startTime

            assertEquals(100L, elapsedMs)
            assertEquals(listOf(sharedFromFirst, thirdUser), vm.uiState.value.suggestedAccounts)
            coVerify(exactly = 0) { searchRepository.searchActors("art", any()) }
        }

    @Test
    fun `retryCurrentStep cancels prior in-flight suggestion load so stale response cannot overwrite state`() =
        runTest(testDispatcher) {
            val firstDeferred = CompletableDeferred<Result<List<ProfileView>>>()
            val staleUser = ProfileView("did:plc:stale", "stale.bsky.social", "Stale", null, null)
            val freshUser = ProfileView("did:plc:fresh", "fresh.bsky.social", "Fresh", null, null)
            val attempt = AtomicInteger(0)

            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } coAnswers {
                if (attempt.getAndIncrement() == 0) {
                    firstDeferred.await()
                } else {
                    Result.success(listOf(freshUser))
                }
            }

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep()
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.retryCurrentStep()
            advanceUntilIdle()
            assertEquals(listOf(freshUser), vm.uiState.value.suggestedAccounts)
            assertFalse(vm.uiState.value.isLoading)

            // Completing the stale deferred after cancellation must not overwrite newer state
            firstDeferred.complete(Result.success(listOf(staleUser)))
            advanceUntilIdle()
            assertEquals(listOf(freshUser), vm.uiState.value.suggestedAccounts)
        }

    @Test
    fun `forward navigation to starter packs cancels in-flight suggested accounts load`() =
        runTest(testDispatcher) {
            val accountsDeferred = CompletableDeferred<Result<List<ProfileView>>>()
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
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } coAnswers {
                accountsDeferred.await()
            }
            coEvery { searchRepository.getSuggestedStarterPacks() } returns Result.success(listOf(packItem))

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep() // -> SUGGESTED_ACCOUNTS (in flight)
            runCurrent()
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, vm.uiState.value.currentStep)
            assertTrue(vm.uiState.value.isLoading)

            vm.nextStep() // -> SUGGESTED_STARTER_PACKS while accounts load is still in flight
            advanceUntilIdle()

            assertEquals(OnboardingStep.SUGGESTED_STARTER_PACKS, vm.uiState.value.currentStep)
            assertEquals(listOf(packItem), vm.uiState.value.suggestedStarterPacks)
            assertFalse(vm.uiState.value.isLoading)
            assertNull(vm.uiState.value.error)

            // Late failure from the cancelled accounts call must not pollute starter packs error state
            accountsDeferred.complete(Result.failure(RuntimeException("stale accounts failure")))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.SUGGESTED_STARTER_PACKS, state.currentStep)
            assertEquals(listOf(packItem), state.suggestedStarterPacks)
            assertFalse(state.isLoading)
            assertNull(state.error)
        }

    @Test
    fun `backward navigation from starter packs cancels in-flight starter packs load`() =
        runTest(testDispatcher) {
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            val starterPacksDeferred = CompletableDeferred<Result<List<StarterPackItem>>>()
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } returns Result.success(listOf(techUser))
            coEvery { searchRepository.getSuggestedStarterPacks() } coAnswers {
                starterPacksDeferred.await()
            }

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep() // -> SUGGESTED_ACCOUNTS
            advanceUntilIdle()
            assertEquals(listOf(techUser), vm.uiState.value.suggestedAccounts)

            vm.nextStep() // -> SUGGESTED_STARTER_PACKS (in flight)
            runCurrent()
            assertEquals(OnboardingStep.SUGGESTED_STARTER_PACKS, vm.uiState.value.currentStep)
            assertTrue(vm.uiState.value.isLoading)

            vm.previousStep() // -> back to SUGGESTED_ACCOUNTS while starter packs load is in flight
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, vm.uiState.value.currentStep)
            assertFalse(vm.uiState.value.isLoading)
            assertNull(vm.uiState.value.error)

            // Late failure from the cancelled starter packs call must not pollute suggested accounts state
            starterPacksDeferred.complete(Result.failure(RuntimeException("stale starter packs failure")))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, state.currentStep)
            assertEquals(listOf(techUser), state.suggestedAccounts)
            assertTrue(state.suggestedStarterPacks.isEmpty())
            assertFalse(state.isLoading)
            assertNull(state.error)
        }

    @Test
    fun `backward navigation from suggested accounts cancels in-flight accounts load`() =
        runTest(testDispatcher) {
            val accountsDeferred = CompletableDeferred<Result<List<ProfileView>>>()
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } coAnswers {
                accountsDeferred.await()
            }

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep() // -> SUGGESTED_ACCOUNTS (in flight)
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.previousStep() // -> back to INTERESTS
            assertEquals(OnboardingStep.INTERESTS, vm.uiState.value.currentStep)
            assertFalse(vm.uiState.value.isLoading)
            assertNull(vm.uiState.value.error)

            // Late failure from the cancelled accounts call must not pollute interests step
            accountsDeferred.complete(Result.failure(RuntimeException("stale accounts failure")))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.INTERESTS, state.currentStep)
            assertTrue(state.suggestedAccounts.isEmpty())
            assertFalse(state.isLoading)
            assertNull(state.error)
        }

    @Test
    fun `16 selected interests execute in bounded parallel waves of 4 in 400ms virtual time`() =
        runTest(testDispatcher) {
            val inFlight = AtomicInteger(0)
            val peakInFlight = AtomicInteger(0)
            val allCategoryIds = DEFAULT_INTEREST_CATEGORIES.map { it.id }
            assertEquals(16, allCategoryIds.size)

            coEvery { searchRepository.getSuggestedUsersForExplore(any(), any()) } coAnswers {
                val category = firstArg<String>()
                val current = inFlight.incrementAndGet()
                peakInFlight.accumulateAndGet(current, Math::max)
                try {
                    delay(100)
                    Result.success(
                        listOf(
                            ProfileView(
                                did = "did:plc:$category",
                                handle = "$category.bsky.social",
                                displayName = category,
                                avatarUrl = null,
                                description = null,
                            ),
                        ),
                    )
                } finally {
                    inFlight.decrementAndGet()
                }
            }

            val vm = createViewModel()
            allCategoryIds.forEach { vm.toggleInterest(it) }

            val startTime = currentTime
            vm.nextStep()
            advanceUntilIdle()
            val elapsedMs = currentTime - startTime

            val state = vm.uiState.value
            assertEquals(OnboardingViewModel.MAX_CONCURRENT_SUGGESTION_REQUESTS, peakInFlight.get())
            assertEquals(400L, elapsedMs)
            assertEquals(allCategoryIds.map { "did:plc:$it" }, state.suggestedAccounts.map { it.did })
            assertFalse(state.isLoading)
            assertNull(state.error)
        }

    @Test
    fun `goToStep cancels in-flight step load and blocks delayed response from overwriting state`() =
        runTest(testDispatcher) {
            val accountsDeferred = CompletableDeferred<Result<List<ProfileView>>>()
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } coAnswers {
                accountsDeferred.await()
            }

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep() // -> SUGGESTED_ACCOUNTS (in flight)
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.goToStep(OnboardingStep.INTERESTS)
            assertEquals(OnboardingStep.INTERESTS, vm.uiState.value.currentStep)
            assertFalse(vm.uiState.value.isLoading)
            assertNull(vm.uiState.value.error)

            // Delayed failure from the cancelled accounts call must not overwrite state
            accountsDeferred.complete(Result.failure(RuntimeException("late accounts failure")))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.INTERESTS, state.currentStep)
            assertTrue(state.suggestedAccounts.isEmpty())
            assertFalse(state.isLoading)
            assertNull(state.error)
        }

    @Test
    fun `goToStep to suggested accounts refreshes results and persists revised interests after changing interests`() =
        runTest(testDispatcher) {
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            val musicUser = ProfileView("did:plc:music", "music.bsky.social", "Music", null, null)
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } returns Result.success(listOf(techUser))
            coEvery { searchRepository.getSuggestedUsersForExplore("music", any()) } returns Result.success(listOf(musicUser))

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep()
            advanceUntilIdle()
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, vm.uiState.value.currentStep)
            assertEquals(listOf(techUser), vm.uiState.value.suggestedAccounts)

            vm.goToStep(OnboardingStep.INTERESTS)
            vm.toggleInterest("tech")
            vm.toggleInterest("music")
            val revisedState = vm.uiState.value
            assertEquals(setOf("music"), revisedState.selectedInterests)
            assertTrue(revisedState.suggestedAccounts.isEmpty())

            vm.goToStep(OnboardingStep.SUGGESTED_ACCOUNTS)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, state.currentStep)
            assertEquals(setOf("music"), state.selectedInterests)
            assertEquals(listOf(musicUser), state.suggestedAccounts)
            assertFalse(state.isLoading)
            assertNull(state.error)
            coVerify(exactly = 1) { preferencesRepository.setInterests(match { it.toSet() == setOf("tech") }) }
            coVerify(exactly = 1) { preferencesRepository.setInterests(match { it.toSet() == setOf("music") }) }
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore("music", any()) }
        }

    @Test
    fun `nextStep after revising interests refreshes suggested accounts and persists revised interests`() =
        runTest(testDispatcher) {
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            val musicUser = ProfileView("did:plc:music", "music.bsky.social", "Music", null, null)
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } returns Result.success(listOf(techUser))
            coEvery { searchRepository.getSuggestedUsersForExplore("music", any()) } returns Result.success(listOf(musicUser))

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep()
            advanceUntilIdle()
            assertEquals(listOf(techUser), vm.uiState.value.suggestedAccounts)

            vm.previousStep()
            vm.toggleInterest("tech")
            vm.toggleInterest("music")
            vm.nextStep()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, state.currentStep)
            assertEquals(setOf("music"), state.selectedInterests)
            assertEquals(listOf(musicUser), state.suggestedAccounts)
            assertFalse(state.isLoading)
            assertNull(state.error)
            coVerify(exactly = 1) { preferencesRepository.setInterests(match { it.toSet() == setOf("music") }) }
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore("music", any()) }
        }

    @Test
    fun `goToStep to suggested accounts reuses loaded results when interests are unchanged`() =
        runTest(testDispatcher) {
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } returns Result.success(listOf(techUser))

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep()
            advanceUntilIdle()
            assertEquals(listOf(techUser), vm.uiState.value.suggestedAccounts)

            vm.goToStep(OnboardingStep.INTERESTS)
            vm.goToStep(OnboardingStep.SUGGESTED_ACCOUNTS)
            advanceUntilIdle()

            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, vm.uiState.value.currentStep)
            assertEquals(setOf("tech"), vm.uiState.value.selectedInterests)
            assertEquals(listOf(techUser), vm.uiState.value.suggestedAccounts)
            coVerify(exactly = 1) { searchRepository.getSuggestedUsersForExplore("tech", any()) }
            coVerify(exactly = 1) { preferencesRepository.setInterests(match { it.toSet() == setOf("tech") }) }
        }

    @Test
    fun `goToStep after revising interests cancels prior in-flight load and keeps refreshed results`() =
        runTest(testDispatcher) {
            val techDeferred = CompletableDeferred<Result<List<ProfileView>>>()
            val techUser = ProfileView("did:plc:tech", "tech.bsky.social", "Tech", null, null)
            val musicUser = ProfileView("did:plc:music", "music.bsky.social", "Music", null, null)
            coEvery { searchRepository.getSuggestedUsersForExplore("tech", any()) } coAnswers { techDeferred.await() }
            coEvery { searchRepository.getSuggestedUsersForExplore("music", any()) } returns Result.success(listOf(musicUser))

            val vm = createViewModel()
            vm.toggleInterest("tech")
            vm.nextStep() // -> SUGGESTED_ACCOUNTS (tech in flight)
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.goToStep(OnboardingStep.INTERESTS)
            vm.toggleInterest("tech")
            vm.toggleInterest("music")
            vm.goToStep(OnboardingStep.SUGGESTED_ACCOUNTS)
            advanceUntilIdle()

            assertEquals(listOf(musicUser), vm.uiState.value.suggestedAccounts)

            // Late response from cancelled tech load must not overwrite music results
            techDeferred.complete(Result.success(listOf(techUser)))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(OnboardingStep.SUGGESTED_ACCOUNTS, state.currentStep)
            assertEquals(setOf("music"), state.selectedInterests)
            assertEquals(listOf(musicUser), state.suggestedAccounts)
            assertFalse(state.isLoading)
            assertNull(state.error)
        }
}
