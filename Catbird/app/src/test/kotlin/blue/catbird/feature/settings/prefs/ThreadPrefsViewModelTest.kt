package blue.catbird.feature.settings.prefs

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadPrefsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)

    private fun createDefaultPreferences(): BskyPreferences = BskyPreferences(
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
        threadViewPrefs = ThreadViewPrefs(sort = "hotness", treeViewEnabled = false),
        interests = emptyList(),
        birthDate = null,
        verificationHideBadges = false,
        postInteractionSettings = null,
        passthrough = emptyList(),
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `selectSort writes only sort field`() = runTest {
        coEvery { preferencesRepository.setThreadViewPrefs(sort = "oldest", treeViewEnabled = null) } returns Result.success(Unit)

        val vm = ThreadPrefsViewModel(preferencesRepository)
        backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setSort("oldest")
        advanceUntilIdle()

        coVerify(exactly = 1) { preferencesRepository.setThreadViewPrefs(sort = "oldest", treeViewEnabled = null) }
        assertEquals("oldest", vm.uiState.value.sort)
    }

    @Test
    fun `setTreeView writes only treeView field`() = runTest {
        coEvery { preferencesRepository.setThreadViewPrefs(sort = null, treeViewEnabled = true) } returns Result.success(Unit)

        val vm = ThreadPrefsViewModel(preferencesRepository)
        backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.setTreeView(true)
        advanceUntilIdle()

        coVerify(exactly = 1) { preferencesRepository.setThreadViewPrefs(sort = null, treeViewEnabled = true) }
        assertTrue(vm.uiState.value.treeView)
    }
}
