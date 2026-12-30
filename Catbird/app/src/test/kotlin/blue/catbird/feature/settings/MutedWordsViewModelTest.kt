package blue.catbird.feature.settings

import blue.catbird.data.prefs.MutedWordConflictException
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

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
    fun addMutedWord_calls_upsertMutedWords_and_updates_state() =
        runTest {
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
                    },
                )
            }
        }

    @Test
    fun addMutedWord_failure_surfaces_error() =
        runTest {
            coEvery { preferencesRepository.upsertMutedWords(any()) } returns Result.failure(RuntimeException("Network error"))

            val viewModel = MutedWordsViewModel(preferencesRepository)
            advanceUntilIdle()

            viewModel.setField("error_word")
            viewModel.add()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals("We couldn't add that muted word right now. Please try again.", state.error)
        }

    @Test
    fun updateMutedWord_preserves_existing_expiry_when_duration_is_null() =
        runTest {
            val captured = slot<MutedWord>()
            val capturedOriginal = slot<MutedWord>()
            coEvery {
                preferencesRepository.updateMutedWord(capture(captured), capture(capturedOriginal))
            } returns Result.success(Unit)

            val existingExpiry = Instant.now().plusSeconds(3600)
            val original =
                MutedWord(
                    id = "tid-1",
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG),
                    actorTarget = "all",
                    expiresAt = existingExpiry,
                )

            val viewModel = MutedWordsViewModel(preferencesRepository)
            advanceUntilIdle()

            viewModel.update(
                word = original,
                tagsOnly = true,
                excludeFollowing = true,
                duration = null,
            )
            advanceUntilIdle()

            assertEquals(original, capturedOriginal.captured)
            assertEquals("tid-1", captured.captured.id)
            assertEquals("spoiler", captured.captured.value)
            assertEquals(setOf(MutedWordTarget.TAG), captured.captured.targets)
            assertEquals("exclude-following", captured.captured.actorTarget)
            assertEquals(existingExpiry, captured.captured.expiresAt)
            assertFalse(viewModel.uiState.value.isSaving)
            assertNull(viewModel.uiState.value.error)
        }

    @Test
    fun updateMutedWord_updates_and_clears_expiry_when_duration_changes() =
        runTest {
            val captured = mutableListOf<MutedWord>()
            val capturedOriginals = mutableListOf<MutedWord>()
            coEvery {
                preferencesRepository.updateMutedWord(capture(captured), capture(capturedOriginals))
            } returns Result.success(Unit)

            val original =
                MutedWord(
                    id = "tid-2",
                    value = "crypto",
                    targets = setOf(MutedWordTarget.TAG),
                    actorTarget = "exclude-following",
                    expiresAt = Instant.now().minusSeconds(60),
                )

            val viewModel = MutedWordsViewModel(preferencesRepository)
            advanceUntilIdle()

            val before = Instant.now()
            viewModel.update(
                word = original,
                tagsOnly = false,
                excludeFollowing = false,
                duration = MuteDuration.DAYS_7,
            )
            advanceUntilIdle()

            viewModel.update(
                word = captured[0],
                tagsOnly = false,
                excludeFollowing = false,
                duration = MuteDuration.FOREVER,
            )
            advanceUntilIdle()

            assertEquals(2, captured.size)
            assertEquals(original, capturedOriginals[0])
            assertEquals(captured[0], capturedOriginals[1])
            assertEquals(setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG), captured[0].targets)
            assertEquals("all", captured[0].actorTarget)
            assertNotNull(captured[0].expiresAt)
            assertTrue(captured[0].expiresAt!!.isAfter(before))

            assertNull(captured[1].expiresAt)
            assertFalse(viewModel.uiState.value.isSaving)
        }

    @Test
    fun updateMutedWord_failure_surfaces_error() =
        runTest {
            coEvery {
                preferencesRepository.updateMutedWord(any(), any())
            } returns Result.failure(RuntimeException("Network error"))

            val original =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG),
                    actorTarget = "all",
                    expiresAt = null,
                )

            val viewModel = MutedWordsViewModel(preferencesRepository)
            advanceUntilIdle()

            viewModel.update(
                word = original,
                tagsOnly = true,
                excludeFollowing = false,
                duration = null,
            )
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isSaving)
            assertEquals("We couldn't update that muted word right now. Please try again.", state.error)
        }

    @Test
    fun renewMutedWord_updates_expiry_and_preserves_other_fields() =
        runTest {
            val captured = slot<MutedWord>()
            val capturedOriginal = slot<MutedWord>()
            coEvery {
                preferencesRepository.updateMutedWord(capture(captured), capture(capturedOriginal))
            } returns Result.success(Unit)

            val expired =
                MutedWord(
                    id = null,
                    value = "legacy-word",
                    targets = setOf(MutedWordTarget.TAG),
                    actorTarget = "exclude-following",
                    expiresAt = Instant.now().minusSeconds(3600),
                )

            val viewModel = MutedWordsViewModel(preferencesRepository)
            advanceUntilIdle()

            val before = Instant.now()
            viewModel.renew(expired, MuteDuration.HOURS_24)
            advanceUntilIdle()

            assertEquals(expired, capturedOriginal.captured)
            assertNull(captured.captured.id)
            assertEquals("legacy-word", captured.captured.value)
            assertEquals(setOf(MutedWordTarget.TAG), captured.captured.targets)
            assertEquals("exclude-following", captured.captured.actorTarget)
            assertNotNull(captured.captured.expiresAt)
            assertTrue(captured.captured.expiresAt!!.isAfter(before))
            assertFalse(viewModel.uiState.value.isSaving)
            assertNull(viewModel.uiState.value.error)
        }

    @Test
    fun updateMutedWord_conflict_surfaces_stale_edit_message() =
        runTest {
            coEvery {
                preferencesRepository.updateMutedWord(any(), any())
            } returns Result.failure(MutedWordConflictException())

            val original =
                MutedWord(
                    id = null,
                    value = "spoiler",
                    targets = setOf(MutedWordTarget.CONTENT),
                    actorTarget = "all",
                    expiresAt = null,
                )

            val viewModel = MutedWordsViewModel(preferencesRepository)
            advanceUntilIdle()

            viewModel.update(
                word = original,
                tagsOnly = false,
                excludeFollowing = true,
                duration = null,
            )
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isSaving)
            assertEquals(MutedWordsViewModel.STALE_MUTED_WORD_CONFLICT_MESSAGE, state.error)
        }
}
