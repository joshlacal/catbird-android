package blue.catbird.feature.moderation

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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VerificationSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)

    private fun mockPreferences(hideBadges: Boolean) = BskyPreferences(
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
        verificationHideBadges = hideBadges,
        postInteractionSettings = null,
        passthrough = emptyList(),
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `toggling hide badges writes preference and reflects server state`() = runTest {
        val prefsFlow = MutableStateFlow(mockPreferences(hideBadges = false))
        every { preferencesRepository.preferences } returns prefsFlow
        coEvery { preferencesRepository.refresh() } returns Result.success(mockPreferences(false))
        coEvery { preferencesRepository.setVerificationHideBadges(true) } coAnswers {
            prefsFlow.value = mockPreferences(hideBadges = true)
            Result.success(Unit)
        }

        val vm = VerificationSettingsViewModel(preferencesRepository)
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
        advanceUntilIdle()

        assertFalse(vm.uiState.value.hideBadges)
        assertFalse(vm.uiState.value.loading)

        vm.setHideBadges(true)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.hideBadges)
        assertFalse(vm.uiState.value.saving)
        assertNull(vm.uiState.value.error)
        coVerify(exactly = 1) { preferencesRepository.setVerificationHideBadges(true) }
    }

    @Test
    fun `failure sets error state`() = runTest {
        val prefsFlow = MutableStateFlow(mockPreferences(hideBadges = false))
        every { preferencesRepository.preferences } returns prefsFlow
        coEvery { preferencesRepository.refresh() } returns Result.success(mockPreferences(false))
        coEvery { preferencesRepository.setVerificationHideBadges(true) } returns Result.failure(RuntimeException("Network error"))

        val vm = VerificationSettingsViewModel(preferencesRepository)
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
        advanceUntilIdle()

        vm.setHideBadges(true)
        advanceUntilIdle()

        assertEquals("Couldn't save verification settings", vm.uiState.value.error)
        assertFalse(vm.uiState.value.saving)

        vm.clearError()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }
}
