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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class FollowingFeedPrefsViewModelTest {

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
        feedViewPrefs = FeedViewPrefs(hideReplies = false, hideReposts = false, hideQuotePosts = false),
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
        every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `toggleShowReplies optimistic update then rollback on failure`() = runTest {
        coEvery { preferencesRepository.setFeedViewPrefs(any()) } returns Result.failure(IOException())

        val vm = FollowingFeedPrefsViewModel(preferencesRepository)
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
        advanceUntilIdle()

        vm.setShowReplies(false)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showReplies)
    }

    @Test
    fun `toggleShowReposts calls setFeedViewPrefs`() = runTest {
        coEvery { preferencesRepository.setFeedViewPrefs(any()) } returns Result.success(Unit)

        val vm = FollowingFeedPrefsViewModel(preferencesRepository)
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
        advanceUntilIdle()

        vm.setShowReposts(false)
        advanceUntilIdle()

        coVerify(exactly = 1) { preferencesRepository.setFeedViewPrefs(any()) }
    }
}
