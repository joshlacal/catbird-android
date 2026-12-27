package blue.catbird.feature.feeds

import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.FeedLibraryChanged
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.SavedFeedLibrary
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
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
    fun `a missing list cannot be removed by saving an unrelated reorder`() =
        runTest {
            val a = info("a", "at://a", true)
            val b = info("b", "at://b", true)
            val list = info("c", "at://c", false, SavedFeedType.LIST)
            val feeds = listOfNotNull(a.savedFeed, b.savedFeed, list.savedFeed)
            coEvery { prefsRepo.loadFeedLibrary() } returns Result.success(SavedFeedLibrary("did:plc:test", feeds))
            coEvery { hydrator.hydrate(feeds.take(2)) } returns Result.success(listOf(a, b))
            coEvery { hydrator.hydrate(feeds.takeLast(1)) } returnsMany listOf(Result.success(emptyList()), Result.success(listOf(list)))
            coEvery { prefsRepo.overwriteSavedFeeds(any(), any()) } returns Result.success(Unit)
            val vm = SavedFeedsEditorViewModel(prefsRepo, hydrator)
            advanceUntilIdle()
            vm.movePinned(0, 1)
            vm.save()
            advanceUntilIdle()
            vm.addFollowingFeed()
            vm.addRecommendedFeeds()
            advanceUntilIdle()
            coVerify(exactly = 0) { prefsRepo.overwriteSavedFeeds(any(), any()) }
            assertTrue(vm.uiState.value.error != null)
            vm.loadFeeds()
            advanceUntilIdle()
            assertEquals(listOf(list), vm.uiState.value.saved)
            vm.movePinned(0, 1)
            vm.save()
            advanceUntilIdle()
            coVerify(exactly = 1) { prefsRepo.overwriteSavedFeeds(any(), listOfNotNull(b.savedFeed, a.savedFeed, list.savedFeed)) }
        }

    @Test
    fun `movePinned reorders items and marks hasUnsavedChanges`() =
        runTest {
            val fA = SavedFeed("3ka", SavedFeedType.FEED, "at://a", pinned = true)
            val fB = SavedFeed("3kb", SavedFeedType.FEED, "at://b", pinned = true)
            val fC = SavedFeed("3kc", SavedFeedType.FEED, "at://c", pinned = false)

            val prefs = SavedFeedLibrary("did:plc:test", listOf(fA, fB, fC))
            coEvery { prefsRepo.loadFeedLibrary() } returns Result.success(prefs)
            coEvery { hydrator.hydrate(listOf(fA, fB)) } returns
                Result.success(listOf(info("3ka", "at://a", true), info("3kb", "at://b", true)))
            coEvery { hydrator.hydrate(listOf(fC)) } returns Result.success(listOf(info("3kc", "at://c", false)))
            coEvery { prefsRepo.overwriteSavedFeeds(any(), any()) } returns Result.success(Unit)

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
                    prefs,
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
            val prefs = SavedFeedLibrary("did:plc:test", listOf(fA))
            coEvery { prefsRepo.loadFeedLibrary() } returns Result.success(prefs)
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
            val prefs = SavedFeedLibrary("did:plc:test", listOf(fA, fB))
            coEvery { prefsRepo.loadFeedLibrary() } returns Result.success(prefs)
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

    @Test
    fun `a server conflict pauses the editor and blocks a second save`() =
        runTest {
            val a = info("a", "at://a", true)
            val feeds = listOfNotNull(a.savedFeed)
            val snapshot = SavedFeedLibrary("did:plc:reader", feeds)
            coEvery { prefsRepo.loadFeedLibrary() } returns Result.success(snapshot)
            coEvery { hydrator.hydrate(feeds) } returns Result.success(listOf(a))
            coEvery { hydrator.hydrate(emptyList()) } returns Result.success(emptyList())
            coEvery { prefsRepo.overwriteSavedFeeds(snapshot, any()) } returns Result.failure(FeedLibraryChanged())
            val vm = SavedFeedsEditorViewModel(prefsRepo, hydrator)
            advanceUntilIdle()
            vm.unpinFeed(a)
            vm.save()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.error != null)
            assertFalse(vm.uiState.value.isSaving)
            vm.save()
            vm.addFollowingFeed()
            advanceUntilIdle()
            coVerify(exactly = 1) { prefsRepo.overwriteSavedFeeds(any(), any()) }
        }
}
