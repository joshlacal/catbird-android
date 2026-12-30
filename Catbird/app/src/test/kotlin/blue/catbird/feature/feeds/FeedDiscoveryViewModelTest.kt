package blue.catbird.feature.feeds

import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.data.repository.FeedRepository
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.petrel.generated.AppBskyUnspeccedGetPopularFeedGeneratorsOutput
import blue.catbird.petrel.generated.AppBskyUnspeccedGetPopularFeedGeneratorsParameters
import blue.catbird.petrel.generated.getPopularFeedGenerators
import blue.catbird.petrel.network.ATProtoResponse
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.util.MainDispatcherRule
import blue.catbird.util.recordFixtureCid
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class FeedDiscoveryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = mockk<ATProtoClient>(relaxed = true)
    private val feedRepo = mockk<FeedRepository>(relaxed = true)
    private val prefsRepo = mockk<PreferencesRepository>(relaxed = true)
    private val hydrator = mockk<SavedFeedsHydrator>(relaxed = true)
    private val moderationEngine = mockk<ModerationEngine>(relaxed = true)
    private val prefsFlow = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(savedFeeds = emptyList()))

    private val feedUriA = "at://did:plc:creator/app.bsky.feed.generator/art"
    private val feedUriB = "at://did:plc:creator/app.bsky.feed.generator/indie"
    private val feedUriC = "at://did:plc:creator/app.bsky.feed.generator/android"

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyUnspeccedGetPopularFeedGeneratorsKt")
        every { prefsRepo.preferences } returns prefsFlow
        every { hydrator.pinnedFeedInfos() } returns flowOf(Result.success(emptyList()))
        every { hydrator.savedFeedInfos() } returns flowOf(Result.success(emptyList()))
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.AppBskyUnspeccedGetPopularFeedGeneratorsKt")
    }

    private fun generator(
        uri: String,
        name: String,
    ) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(uri),
        cid = CID(recordFixtureCid(name)),
        did = DID.parse("did:plc:creator"),
        creator =
            AppBskyActorDefsProfileView(
                did = DID.parse("did:plc:creator"),
                handle = Handle("creator.bsky.social"),
                displayName = "Creator",
                avatar = null,
            ),
        displayName = name,
        likeCount = 42L,
        indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
    )

    private fun createViewModel(): FeedDiscoveryViewModel =
        FeedDiscoveryViewModel(
            client = client,
            feedRepository = feedRepo,
            preferencesRepository = prefsRepo,
            hydrator = hydrator,
            moderationEngine = moderationEngine,
        )

    @Test
    fun `savedFeedUris tracks preferences reactively`() =
        runTest {
            coEvery {
                client.app.bsky.unspecced
                    .getPopularFeedGenerators(any())
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = emptyList()))

            val vm = createViewModel()
            advanceUntilIdle()
            assertTrue(
                vm.uiState.value.savedFeedUris
                    .isEmpty(),
            )

            prefsFlow.value =
                prefsFlow.value.copy(
                    savedFeeds = listOf(SavedFeed("id1", SavedFeedType.FEED, feedUriA, pinned = true)),
                )
            advanceUntilIdle()

            assertEquals(setOf(feedUriA), vm.uiState.value.savedFeedUris)
        }

    @Test
    fun `pinOrSaveFeed tracks in-flight state, prevents duplicate calls, and emits Saved`() =
        runTest {
            coEvery {
                client.app.bsky.unspecced
                    .getPopularFeedGenerators(any())
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = listOf(generator(feedUriA, "Art"))))

            val deferred = CompletableDeferred<Result<Unit>>()
            coEvery { prefsRepo.addSavedFeeds(any()) } coAnswers { deferred.await() }

            val vm = createViewModel()
            advanceUntilIdle()

            val events = mutableListOf<FeedDiscoveryEvent>()
            val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

            // First tap enters saving state
            vm.pinOrSaveFeed(feedUriA)
            assertTrue(feedUriA in vm.uiState.value.savingFeedUris)

            // Duplicate tap while in-flight is ignored
            vm.pinOrSaveFeed(feedUriA)
            advanceUntilIdle()
            coVerify(exactly = 1) { prefsRepo.addSavedFeeds(any()) }

            // Complete save
            deferred.complete(Result.success(Unit))
            advanceUntilIdle()

            assertFalse(feedUriA in vm.uiState.value.savingFeedUris)
            assertTrue(feedUriA in vm.uiState.value.savedFeedUris)
            assertEquals(listOf(FeedDiscoveryEvent.Saved(feedUriA)), events)

            // Duplicate tap after saved is ignored
            vm.pinOrSaveFeed(feedUriA)
            advanceUntilIdle()
            coVerify(exactly = 1) { prefsRepo.addSavedFeeds(any()) }

            collectJob.cancel()
        }

    @Test
    fun `pinOrSaveFeed clears saving state and emits SaveFailed on failure, allowing retry`() =
        runTest {
            coEvery {
                client.app.bsky.unspecced
                    .getPopularFeedGenerators(any())
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = listOf(generator(feedUriA, "Art"))))

            coEvery { prefsRepo.addSavedFeeds(any()) } returnsMany
                listOf(
                    Result.failure(IOException("Network offline")),
                    Result.success(Unit),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            val events = mutableListOf<FeedDiscoveryEvent>()
            val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events.add(it) } }

            vm.pinOrSaveFeed(feedUriA)
            advanceUntilIdle()

            assertFalse(feedUriA in vm.uiState.value.savingFeedUris)
            assertFalse(feedUriA in vm.uiState.value.savedFeedUris)
            assertEquals(1, events.size)
            assertTrue(events[0] is FeedDiscoveryEvent.SaveFailed)
            assertEquals(feedUriA, (events[0] as FeedDiscoveryEvent.SaveFailed).feedUri)

            // Retry succeeds
            vm.pinOrSaveFeed(feedUriA)
            advanceUntilIdle()

            assertFalse(feedUriA in vm.uiState.value.savingFeedUris)
            assertTrue(feedUriA in vm.uiState.value.savedFeedUris)
            assertEquals(2, events.size)
            assertEquals(FeedDiscoveryEvent.Saved(feedUriA), events[1])
            coVerify(exactly = 2) { prefsRepo.addSavedFeeds(any()) }

            collectJob.cancel()
        }

    @Test
    fun `1-character search query skips network search while 2-character query searches`() =
        runTest {
            coEvery {
                client.app.bsky.unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.query == null },
                )
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = emptyList()))

            coEvery {
                client.app.bsky.unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.query == "ar" },
                )
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = listOf(generator(feedUriA, "Art"))))

            val vm = createViewModel()
            advanceUntilIdle()

            vm.onSearchQueryChanged("a")
            advanceTimeBy(1_000L)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isSearching)
            assertTrue(
                vm.uiState.value.searchResults
                    .isEmpty(),
            )
            val unspecced = client.app.bsky.unspecced
            coVerify(exactly = 0) {
                unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.query != null },
                )
            }

            vm.onSearchQueryChanged("ar")
            assertTrue(vm.uiState.value.isSearching)
            advanceTimeBy(600L)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isSearching)
            assertEquals(1, vm.uiState.value.searchResults.size)
            assertEquals(
                feedUriA,
                vm.uiState.value.searchResults[0]
                    .uri.value,
            )
        }

    @Test
    fun `loadMorePopular preserves popularFeeds and cursor on error and retries successfully`() =
        runTest {
            val page1 = listOf(generator(feedUriA, "Art"), generator(feedUriB, "Indie"))
            val page2 = listOf(generator(feedUriC, "Android"))

            coEvery {
                client.app.bsky.unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.cursor == null && it.query == null },
                )
            } returns
                ATProtoResponse(
                    200,
                    AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = page1, cursor = "cursor-1"),
                )

            var failOnce = true
            coEvery {
                client.app.bsky.unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.cursor == "cursor-1" },
                )
            } coAnswers {
                if (failOnce) {
                    failOnce = false
                    throw IOException("Timeout")
                }
                ATProtoResponse(
                    200,
                    AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = page2, cursor = "cursor-2"),
                )
            }

            val vm = createViewModel()
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.popularFeeds.size)
            assertEquals("cursor-1", vm.uiState.value.cursor)
            assertNull(vm.uiState.value.loadMoreError)

            // First pagination attempt fails
            vm.loadMorePopular()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoadingMore)
            assertEquals(2, vm.uiState.value.popularFeeds.size)
            assertEquals("cursor-1", vm.uiState.value.cursor)
            assertNotNull(vm.uiState.value.loadMoreError)

            // Retry resumes from preserved cursor
            vm.loadMorePopular()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoadingMore)
            assertNull(vm.uiState.value.loadMoreError)
            assertEquals(3, vm.uiState.value.popularFeeds.size)
            assertEquals("cursor-2", vm.uiState.value.cursor)
        }

    @Test
    fun `popular pagination deduplicates rows, terminates repeated cursors, and prevents back-to-back double-fetches`() =
        runTest {
            val page1 = listOf(generator(feedUriA, "Art"), generator(feedUriA, "Art Dup"), generator(feedUriB, "Indie"))
            val page2 = listOf(generator(feedUriB, "Indie Dup"), generator(feedUriC, "Android"))
            val page2Deferred = CompletableDeferred<ATProtoResponse<AppBskyUnspeccedGetPopularFeedGeneratorsOutput>>()
            val unspecced = client.app.bsky.unspecced

            coEvery {
                unspecced.getPopularFeedGenerators(match { it.cursor == null && it.query == null })
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = page1, cursor = "c1"))
            coEvery {
                unspecced.getPopularFeedGenerators(match { it.cursor == "c1" })
            } coAnswers { page2Deferred.await() }
            coEvery {
                unspecced.getPopularFeedGenerators(match { it.cursor == "c2" })
            } returns
                ATProtoResponse(
                    200,
                    AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = listOf(generator(feedUriC, "Again")), cursor = "c1"),
                )

            val vm = createViewModel()
            advanceUntilIdle()
            assertEquals(
                listOf(feedUriA, feedUriB),
                vm.uiState.value.popularFeeds
                    .map { it.uri.value },
            )

            // Back-to-back loadMorePopular() and non-refresh loadPopularFeeds() do not double-fetch
            vm.loadMorePopular()
            assertTrue(vm.uiState.value.isLoadingMore)
            vm.loadMorePopular()
            vm.loadPopularFeeds()

            page2Deferred.complete(
                ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = page2, cursor = "c2")),
            )
            advanceUntilIdle()

            coVerify(exactly = 1) { unspecced.getPopularFeedGenerators(match { it.cursor == "c1" }) }
            coVerify(exactly = 1) { unspecced.getPopularFeedGenerators(match { it.cursor == null && it.query == null }) }
            val page2Uris =
                vm.uiState.value.popularFeeds
                    .map { it.uri.value }
            assertEquals(listOf(feedUriA, feedUriB, feedUriC), page2Uris)
            assertEquals("c2", vm.uiState.value.cursor)

            // Repeated cursor c1 terminates pagination cleanly
            vm.loadMorePopular()
            advanceUntilIdle()
            assertNull(vm.uiState.value.cursor)
            val page3Uris =
                vm.uiState.value.popularFeeds
                    .map { it.uri.value }
            assertEquals(listOf(feedUriA, feedUriB, feedUriC), page3Uris)
        }

    @Test
    fun `searchResults deduplicates duplicate generator URIs`() =
        runTest {
            coEvery {
                client.app.bsky.unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.query == null },
                )
            } returns ATProtoResponse(200, AppBskyUnspeccedGetPopularFeedGeneratorsOutput(feeds = emptyList()))

            coEvery {
                client.app.bsky.unspecced.getPopularFeedGenerators(
                    match<AppBskyUnspeccedGetPopularFeedGeneratorsParameters> { it.query == "art" },
                )
            } returns
                ATProtoResponse(
                    200,
                    AppBskyUnspeccedGetPopularFeedGeneratorsOutput(
                        feeds =
                            listOf(
                                generator(feedUriA, "Art"),
                                generator(feedUriA, "Art Duplicate"),
                                generator(feedUriB, "Art Indie"),
                            ),
                    ),
                )

            val vm = createViewModel()
            advanceUntilIdle()

            vm.onSearchQueryChanged("art")
            advanceTimeBy(600L)
            advanceUntilIdle()

            val searchUris =
                vm.uiState.value.searchResults
                    .map { it.uri.value }
            assertEquals(listOf(feedUriA, feedUriB), searchUris)
        }
}
