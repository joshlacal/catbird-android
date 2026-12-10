package blue.catbird.feature.feeds

import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SavedFeedsEditorViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
    private val hydrator = mockk<SavedFeedsHydrator>(relaxed = true)

    private fun info(
        id: String,
        uri: String,
        pinned: Boolean,
        type: SavedFeedType = SavedFeedType.FEED,
    ) = FeedSourceInfo(
        savedFeed = SavedFeed(id, type, uri, pinned),
        descriptor = FeedDescriptor.Feedgen(uri),
        uri = uri,
        displayName = "Feed $id",
        avatarUrl = null,
        creatorDid = "did:plc:creator",
        creatorHandle = "creator",
        likeCount = 10,
        acceptsInteractions = false,
        generatorDid = null,
        contentMode = null,
    )

    @Test
    fun `movePinned reorders items and marks hasUnsavedChanges`() =
        runTest {
            val fA = SavedFeed("3ka", SavedFeedType.FEED, "at://a", pinned = true)
            val fB = SavedFeed("3kb", SavedFeedType.FEED, "at://b", pinned = true)
            val fC = SavedFeed("3kc", SavedFeedType.FEED, "at://c", pinned = false)

            val prefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(savedFeeds = listOf(fA, fB, fC))
            every { prefsRepo.preferences } returns MutableStateFlow(prefs)
            coEvery { hydrator.hydrate(listOf(fA, fB)) } returns
                Result.success(listOf(info("3ka", "at://a", true), info("3kb", "at://b", true)))
            coEvery { hydrator.hydrate(listOf(fC)) } returns Result.success(listOf(info("3kc", "at://c", false)))
            coEvery { prefsRepo.overwriteSavedFeeds(any()) } returns Result.success(Unit)

            val vm = SavedFeedsEditorViewModel(prefsRepo, hydrator)
            advanceUntilIdle()

            assertEquals(
                listOf("at://a", "at://b"),
                vm.uiState.value.pinned
                    .map { it.uri },
            )
            assertFalse(vm.uiState.value.hasUnsavedChanges)

            vm.movePinned(fromIndex = 0, toIndex = 1)
            assertEquals(
                listOf("at://b", "at://a"),
                vm.uiState.value.pinned
                    .map { it.uri },
            )
            assertTrue(vm.uiState.value.hasUnsavedChanges)

            vm.save()
            advanceUntilIdle()

            coVerify {
                prefsRepo.overwriteSavedFeeds(
                    match { feeds ->
                        feeds.map { it.id } == listOf("3kb", "3ka", "3kc") &&
                            feeds[0].pinned &&
                            feeds[1].pinned &&
                            !feeds[2].pinned
                    },
                )
            }
            assertFalse(vm.uiState.value.hasUnsavedChanges)
        }

    @Test
    fun `unpin moves feed from pinned to saved`() =
        runTest {
            val fA = SavedFeed("3ka", SavedFeedType.FEED, "at://a", pinned = true)
            val prefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(savedFeeds = listOf(fA))
            every { prefsRepo.preferences } returns MutableStateFlow(prefs)
            coEvery { hydrator.hydrate(listOf(fA)) } returns Result.success(listOf(info("3ka", "at://a", true)))
            coEvery { hydrator.hydrate(emptyList()) } returns Result.success(emptyList())

            val vm = SavedFeedsEditorViewModel(prefsRepo, hydrator)
            advanceUntilIdle()

            vm.unpinFeed(vm.uiState.value.pinned[0])
            assertTrue(
                vm.uiState.value.pinned
                    .isEmpty(),
            )
            assertEquals(1, vm.uiState.value.saved.size)
            assertTrue(vm.uiState.value.hasUnsavedChanges)
        }

    @Test
    fun `pinned and unpinned hydration run concurrently and keep order`() =
        runTest {
            val fA = SavedFeed("3ka", SavedFeedType.FEED, "at://a", pinned = true)
            val fB = SavedFeed("3kb", SavedFeedType.FEED, "at://b", pinned = false)
            val prefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(savedFeeds = listOf(fA, fB))
            every { prefsRepo.preferences } returns MutableStateFlow(prefs)
            var active = 0
            var maxActive = 0
            coEvery { hydrator.hydrate(listOf(fA)) } coAnswers {
                active++
                maxActive = maxOf(maxActive, active)
                kotlinx.coroutines.delay(100)
                active--
                Result.success(listOf(info("3ka", "at://a", true)))
            }
            coEvery { hydrator.hydrate(listOf(fB)) } coAnswers {
                active++
                maxActive = maxOf(maxActive, active)
                kotlinx.coroutines.delay(100)
                active--
                Result.success(listOf(info("3kb", "at://b", false)))
            }

            val vm = SavedFeedsEditorViewModel(prefsRepo, hydrator)
            advanceUntilIdle()

            assertEquals(2, maxActive)
            assertEquals(
                listOf("at://a"),
                vm.uiState.value.pinned
                    .map { it.uri },
            )
            assertEquals(
                listOf("at://b"),
                vm.uiState.value.saved
                    .map { it.uri },
            )
            assertFalse(vm.uiState.value.isLoading)
        }
}
