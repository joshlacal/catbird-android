package blue.catbird.feature.settings.prefs

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.InterestCatalog
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
class InterestsSettingsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
    private lateinit var preferencesFlow: MutableStateFlow<BskyPreferences>

    private fun createPreferences(interests: List<String> = emptyList()): BskyPreferences =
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
            threadViewPrefs = ThreadViewPrefs(sort = "hotness", treeViewEnabled = false),
            interests = interests,
            birthDate = null,
            verificationHideBadges = false,
            postInteractionSettings = null,
            passthrough = emptyList(),
        )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        preferencesFlow = MutableStateFlow(createPreferences())
        every { preferencesRepository.preferences } returns preferencesFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial load reflects saved interests from preferences`() =
        runTest(testDispatcher) {
            preferencesFlow.value = createPreferences(interests = listOf("tech", "science", "music"))

            val vm = InterestsSettingsViewModel(preferencesRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            assertEquals(setOf("tech", "science", "music"), vm.uiState.value.selectedInterests)
            assertTrue(
                vm.uiState.value.legacyInterests
                    .isEmpty(),
            )
            assertEquals(24, InterestCatalog.CANONICAL_TAGS.size)
            assertFalse("travel" in InterestCatalog.CANONICAL_TAG_IDS)
        }

    @Test
    fun `toggle updates optimistic state immediately and debounces setInterests by 1500ms`() =
        runTest(testDispatcher) {
            preferencesFlow.value = createPreferences(interests = listOf("news"))
            coEvery { preferencesRepository.setInterests(any()) } coAnswers {
                preferencesFlow.value = preferencesFlow.value.copy(interests = firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("tech")
            runCurrent()
            assertEquals(setOf("news", "tech"), vm.uiState.value.selectedInterests)

            // Rapid second toggle before debounce window elapses should coalesce into a single save
            advanceTimeBy(1000L)
            coVerify(exactly = 0) { preferencesRepository.setInterests(any()) }

            vm.toggleInterest("art")
            runCurrent()
            assertEquals(setOf("news", "tech", "art"), vm.uiState.value.selectedInterests)

            advanceTimeBy(1499L)
            runCurrent()
            coVerify(exactly = 0) { preferencesRepository.setInterests(any()) }

            advanceTimeBy(1L)
            advanceUntilIdle()
            coVerify(exactly = 1) { preferencesRepository.setInterests(listOf("news", "tech", "art")) }
            assertEquals(setOf("news", "tech", "art"), vm.uiState.value.selectedInterests)
        }

    @Test
    fun `failure rolls back optimistic state and emits toast event`() =
        runTest(testDispatcher) {
            preferencesFlow.value = createPreferences(interests = listOf("news"))
            coEvery { preferencesRepository.setInterests(any()) } returns Result.failure(RuntimeException("network error"))

            val vm = InterestsSettingsViewModel(preferencesRepository, backgroundScope)
            val toasts = mutableListOf<String>()
            backgroundScope.launch { vm.uiState.collect {} }
            backgroundScope.launch { vm.toastEvents.collect { toasts.add(it) } }
            runCurrent()

            vm.toggleInterest("gaming")
            runCurrent()
            assertEquals(setOf("news", "gaming"), vm.uiState.value.selectedInterests)

            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            assertEquals(setOf("news"), vm.uiState.value.selectedInterests)
            assertEquals(listOf(InterestsSettingsViewModel.SAVE_ERROR_MESSAGE), toasts)
        }

    @Test
    fun `clearing all interests saves empty list`() =
        runTest(testDispatcher) {
            preferencesFlow.value = createPreferences(interests = listOf("books"))
            coEvery { preferencesRepository.setInterests(any()) } coAnswers {
                preferencesFlow.value = preferencesFlow.value.copy(interests = firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("books")
            runCurrent()
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )

            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) { preferencesRepository.setInterests(emptyList()) }
            assertTrue(
                vm.uiState.value.selectedInterests
                    .isEmpty(),
            )
        }

    @Test
    fun `preserves unrecognized legacy tags when toggling canonical tags and allows removing them`() =
        runTest(testDispatcher) {
            preferencesFlow.value = createPreferences(interests = listOf("travel", "news"))
            coEvery { preferencesRepository.setInterests(any()) } coAnswers {
                preferencesFlow.value = preferencesFlow.value.copy(interests = firstArg())
                Result.success(Unit)
            }

            val vm = InterestsSettingsViewModel(preferencesRepository, backgroundScope)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            assertEquals(listOf("travel"), vm.uiState.value.legacyInterests)

            vm.toggleInterest("tech")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) { preferencesRepository.setInterests(listOf("travel", "news", "tech")) }
            assertEquals(setOf("travel", "news", "tech"), vm.uiState.value.selectedInterests)
            assertEquals(listOf("travel"), vm.uiState.value.legacyInterests)

            // User can also explicitly remove the legacy tag
            vm.toggleInterest("travel")
            advanceTimeBy(InterestsSettingsViewModel.SAVE_DEBOUNCE_MS)
            advanceUntilIdle()

            coVerify(exactly = 1) { preferencesRepository.setInterests(listOf("news", "tech")) }
            assertTrue(
                vm.uiState.value.legacyInterests
                    .isEmpty(),
            )
        }

    @Test
    fun `flushPendingSave persists debounced changes immediately on fast navigation away`() =
        runTest(testDispatcher) {
            preferencesFlow.value = createPreferences(interests = listOf("music"))
            coEvery { preferencesRepository.setInterests(any()) } returns Result.success(Unit)

            val vm = InterestsSettingsViewModel(preferencesRepository, this)
            backgroundScope.launch { vm.uiState.collect {} }
            runCurrent()

            vm.toggleInterest("dev")
            advanceTimeBy(200L)
            coVerify(exactly = 0) { preferencesRepository.setInterests(any()) }

            vm.flushPendingSave()
            advanceUntilIdle()

            coVerify(exactly = 1) { preferencesRepository.setInterests(listOf("music", "dev")) }

            // Subsequent flush is a no-op
            vm.flushPendingSave()
            advanceUntilIdle()
            coVerify(exactly = 1) { preferencesRepository.setInterests(listOf("music", "dev")) }
        }
}
