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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class FollowingFeedPrefsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)

    private fun createDefaultPreferences(
        feedViewPrefs: FeedViewPrefs = FeedViewPrefs(hideReplies = false, hideReposts = false, hideQuotePosts = false),
    ): BskyPreferences =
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
            feedViewPrefs = feedViewPrefs,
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
    fun `toggleShowReplies optimistic update then rollback on failure`() =
        runTest {
            coEvery { preferencesRepository.setFeedViewPrefs(any()) } returns Result.failure(IOException())

            val vm = FollowingFeedPrefsViewModel(preferencesRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.setShowReplies(false)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showReplies)
        }

    @Test
    fun `toggleShowReposts calls setFeedViewPrefs`() =
        runTest {
            coEvery { preferencesRepository.setFeedViewPrefs(any()) } returns Result.success(Unit)

            val vm = FollowingFeedPrefsViewModel(preferencesRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.setShowReposts(false)
            advanceUntilIdle()

            coVerify(exactly = 1) { preferencesRepository.setFeedViewPrefs(any()) }
        }

    @Test
    fun `uiState reflects synced hideRepliesByUnfollowed and hideRepliesByLikeCount`() =
        runTest {
            every { preferencesRepository.preferences } returns
                MutableStateFlow(
                    createDefaultPreferences(
                        FeedViewPrefs(
                            hideReplies = false,
                            hideRepliesByUnfollowed = true,
                            hideRepliesByLikeCount = 10L,
                            hideReposts = false,
                            hideQuotePosts = false,
                        ),
                    ),
                )

            val vm = FollowingFeedPrefsViewModel(preferencesRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.hideRepliesByUnfollowed)
            assertEquals(10L, vm.uiState.value.hideRepliesByLikeCount)
        }

    @Test
    fun `setHideRepliesByUnfollowed updates optimistically and rolls back with toast on failure`() =
        runTest {
            val pending = CompletableDeferred<Result<Unit>>()
            coEvery { preferencesRepository.setFeedViewPrefs(any()) } coAnswers { pending.await() }

            val vm = FollowingFeedPrefsViewModel(preferencesRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            val toastMessages = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.toastEvents.collect { toastMessages.add(it) }
            }
            advanceUntilIdle()

            vm.setHideRepliesByUnfollowed(true)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.hideRepliesByUnfollowed)

            pending.complete(Result.failure(IOException()))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.hideRepliesByUnfollowed)
            assertEquals(listOf("Failed to save preference"), toastMessages)
        }

    @Test
    fun `setHideRepliesByLikeCount persists threshold and clears to null for Off`() =
        runTest {
            var latestPrefs = FeedViewPrefs()
            coEvery { preferencesRepository.setFeedViewPrefs(any()) } answers {
                val updater = firstArg<(FeedViewPrefs) -> FeedViewPrefs>()
                latestPrefs = updater(latestPrefs)
                Result.success(Unit)
            }

            val vm = FollowingFeedPrefsViewModel(preferencesRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            advanceUntilIdle()

            vm.setHideRepliesByLikeCount(5L)
            advanceUntilIdle()
            assertEquals(5L, vm.uiState.value.hideRepliesByLikeCount)
            assertEquals(5L, latestPrefs.hideRepliesByLikeCount)

            vm.setHideRepliesByLikeCount(null)
            advanceUntilIdle()
            assertNull(vm.uiState.value.hideRepliesByLikeCount)
            assertNull(latestPrefs.hideRepliesByLikeCount)
        }

    @Test
    fun `setHideRepliesByLikeCount rolls back with toast on failure`() =
        runTest {
            every { preferencesRepository.preferences } returns
                MutableStateFlow(
                    createDefaultPreferences(FeedViewPrefs(hideRepliesByLikeCount = 5L)),
                )
            val pending = CompletableDeferred<Result<Unit>>()
            coEvery { preferencesRepository.setFeedViewPrefs(any()) } coAnswers { pending.await() }

            val vm = FollowingFeedPrefsViewModel(preferencesRepository)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
            val toastMessages = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.toastEvents.collect { toastMessages.add(it) }
            }
            advanceUntilIdle()

            vm.setHideRepliesByLikeCount(null)
            advanceUntilIdle()
            assertNull(vm.uiState.value.hideRepliesByLikeCount)

            pending.complete(Result.failure(IOException()))
            advanceUntilIdle()
            assertEquals(5L, vm.uiState.value.hideRepliesByLikeCount)
            assertEquals(listOf("Failed to save preference"), toastMessages)
        }
}
