package blue.catbird.feature.settings

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MutedWordsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val prefsFlow = MutableStateFlow<BskyPreferences>(PreferencesMapper.LOGGED_OUT_DEFAULTS)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns prefsFlow
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun addMutedWord_calls_upsertMutedWords_and_updates_state() = runTest {
        coEvery { preferencesRepository.upsertMutedWords(any()) } returns Result.success(Unit)

        val viewModel = MutedWordsViewModel(preferencesRepository)
        advanceUntilIdle()

        viewModel.setField("spoiler")
        viewModel.setExcludeFollowing(true)
        viewModel.add()
        advanceUntilIdle()

        coVerify {
            preferencesRepository.upsertMutedWords(
                match { list ->
                    list.size == 1 &&
                    list[0].value == "spoiler" &&
                    list[0].actorTarget == "exclude-following"
                }
            )
        }
    }

    @Test
    fun addMutedWord_failure_surfaces_error() = runTest {
        coEvery { preferencesRepository.upsertMutedWords(any()) } returns Result.failure(RuntimeException("Network error"))

        val viewModel = MutedWordsViewModel(preferencesRepository)
        advanceUntilIdle()

        viewModel.setField("error_word")
        viewModel.add()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("We couldn't add that muted word right now. Please try again.", state.error)
    }
}
