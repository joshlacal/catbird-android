package blue.catbird.feature.search

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchHistoryRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.PostSearchPage
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.SearchResults
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.domain.search.SavedSearch
import blue.catbird.domain.search.SearchFilters
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val historyRepository: SearchHistoryRepository = mockk(relaxed = true)
    private val postShadowManager: PostShadowManager = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)

    private fun makePost(uri: String): FeedPost {
        return FeedPost(
            uri = uri,
            cid = "cid-$uri",
            author = FeedAuthor("did:plc:author", "author.bsky.social", "Author", null),
            text = "Hello $uri",
            indexedAt = "2024-01-01T00:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null,
        )
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { historyRepository.observeSavedSearches() } returns MutableStateFlow(emptyList())
        every { historyRepository.observeTermHistory() } returns MutableStateFlow(emptyList())
        every { historyRepository.observeRecentProfileDids() } returns MutableStateFlow(emptyList())
        every { postShadowManager.revision } returns MutableStateFlow(0L)
        every { postShadowManager.mergeInto(any()) } answers { firstArg() }
        coEvery { searchRepository.getProfiles(any()) } returns Result.success(emptyList())

        coEvery { searchRepository.searchPosts(any(), any(), any(), any()) } returns
            Result.success(
                PostSearchPage(
                    posts = listOf(makePost("at://did:plc:1/post/1")),
                    cursor = "cursor1",
                    hasMore = true,
                    detectedQueryLanguages = listOf("ja"),
                ),
            )
        coEvery { searchRepository.searchActors(any(), any()) } returns
            Result.success(
                SearchResults(
                    items =
                        listOf(
                            ProfileView("did:plc:1", "user1", "User 1", null, null, false, null, false),
                        ),
                    cursor = "actor-cursor",
                    hasMore = true,
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `post-only filter hides people and feeds tabs and clamps selection`() =
        runTest {
            val vm =
                SearchViewModel(
                    searchRepository,
                    historyRepository,
                    postShadowManager,
                    postInteractionService,
                    profileRepository,
                    SavedStateHandle(),
                )

            vm.submitSearch("cats")
            advanceUntilIdle()
            vm.selectTab(SearchTab.PEOPLE)
            advanceUntilIdle()
            assertEquals(SearchTab.PEOPLE, vm.uiState.value.selectedTab)

            vm.applyFilters(SearchFilters(media = true))
            advanceUntilIdle()
            val state = vm.uiState.value
            assertEquals(listOf(SearchTab.TOP, SearchTab.LATEST), state.visibleTabs)
            assertEquals(SearchTab.TOP, state.selectedTab)
        }

    @Test
    fun `updateInput triggers typeahead with 250ms debounce`() =
        runTest {
            coEvery { searchRepository.searchActorsTypeahead("ali") } returns
                Result.success(
                    listOf(TypeaheadProfile("did:plc:ali", "alice", "Alice", null)),
                )
            val vm =
                SearchViewModel(
                    searchRepository,
                    historyRepository,
                    postShadowManager,
                    postInteractionService,
                    profileRepository,
                    SavedStateHandle(),
                )

            vm.updateInput("ali")
            advanceTimeBy(100)
            coVerify(exactly = 0) { searchRepository.searchActorsTypeahead(any()) }

            advanceTimeBy(200)
            advanceUntilIdle()
            coVerify(exactly = 1) { searchRepository.searchActorsTypeahead("ali") }
            assertEquals(1, vm.uiState.value.typeahead.size)
            assertEquals(
                "alice",
                vm.uiState.value.typeahead
                    .first()
                    .handle,
            )
        }

    @Test
    fun `fixedAuthor locks visible tabs to TOP and LATEST, pins author filter, and skips history`() =
        runTest {
            val handle = SavedStateHandle(mapOf("fixedAuthor" to "did:plc:fixedUser"))
            val vm =
                SearchViewModel(
                    searchRepository,
                    historyRepository,
                    postShadowManager,
                    postInteractionService,
                    profileRepository,
                    handle,
                )

            val state = vm.uiState.value
            assertEquals("did:plc:fixedUser", state.filters.author)
            assertEquals(listOf(SearchTab.TOP, SearchTab.LATEST), state.visibleTabs)

            vm.applyFilters(SearchFilters(media = true))
            advanceUntilIdle()
            assertEquals("did:plc:fixedUser", vm.uiState.value.filters.author)
            assertTrue(vm.uiState.value.filters.media)
            coVerify(exactly = 0) { historyRepository.recordSearch(any(), any()) }
        }

    @Test
    fun `buildShareUrl produces expected URL`() {
        val vm =
            SearchViewModel(
                searchRepository,
                historyRepository,
                postShadowManager,
                postInteractionService,
                profileRepository,
                SavedStateHandle(),
            )

        vm.submitSearch("cats", SearchFilters(media = true, lang = "ja"))
        val url = vm.buildShareUrl()
        assertTrue(url.startsWith("https://bsky.app/search?"))
        assertTrue(url.contains("q=cats"))
        assertTrue(url.contains("media=true"))
        assertTrue(url.contains("lang=ja"))
    }

    private fun newVm() =
        SearchViewModel(
            searchRepository,
            historyRepository,
            postShadowManager,
            postInteractionService,
            profileRepository,
            SavedStateHandle(),
        )

    @Test
    fun `saved search restores the selected results tab and all filters in a single request`() =
        runTest {
            val vm = newVm()
            val search = SavedSearch("Night birds", "owl", SearchFilters(lang = "es", media = true), SearchTab.LATEST, 100)
            vm.openSavedSearch(search)
            advanceUntilIdle()
            assertEquals(SearchTab.LATEST, vm.uiState.value.selectedTab)
            assertEquals(search.filters, vm.uiState.value.filters)
            coVerify(exactly = 1) { searchRepository.searchPosts("owl", search.filters, "recent", null) }
            coVerify(exactly = 0) { searchRepository.searchPosts("owl", any(), "top", any()) }
            coVerify(exactly = 1) { historyRepository.markSavedSearchUsed("Night birds") }
        }

    @Test
    fun `pull to refresh remains active until the visible tab has its replacement page`() =
        runTest {
            val vm = newVm()
            vm.submitSearch("cats")
            advanceUntilIdle()
            val response = CompletableDeferred<Result<PostSearchPage>>()
            coEvery { searchRepository.searchPosts("cats", any(), "top", null) } coAnswers { response.await() }

            vm.refresh()
            runCurrent()
            assertTrue(vm.uiState.value.topPosts.isRefreshing)
            assertFalse(vm.uiState.value.people.isRefreshing)
            assertTrue(
                vm.uiState.value.topPosts.items
                    .isNotEmpty(),
            )

            response.complete(Result.success(PostSearchPage(emptyList(), null, false, emptyList())))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.topPosts.isRefreshing)
            assertTrue(
                vm.uiState.value.topPosts.items
                    .isEmpty(),
            )
        }

    @Test
    fun `canceled search cannot publish a failure over newer results`() =
        runTest {
            val releaseOldRequest = CompletableDeferred<Unit>()
            coEvery { searchRepository.searchPosts("old", any(), any(), any()) } coAnswers {
                runCatching { awaitCancellation() }.onFailure {
                    withContext(NonCancellable) { releaseOldRequest.await() }
                }
            }
            val vm = newVm()
            vm.submitSearch("old")
            runCurrent()
            vm.submitSearch("new")
            advanceUntilIdle()
            releaseOldRequest.complete(Unit)
            advanceUntilIdle()
            assertEquals("new", vm.uiState.value.query)
            assertEquals(null, vm.uiState.value.topPosts.error)
            assertTrue(vm.uiState.value.topPosts.isFetched)
        }

    @Test
    fun `unchanged server cursor ends automatic pagination`() =
        runTest {
            val vm = newVm()
            vm.submitSearch("cats")
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.topPosts.hasMore)
            coVerify(exactly = 1) { searchRepository.searchPosts("cats", any(), "top", "cursor1") }
        }

    @Test
    fun `beginScopedSearch selects the tab without firing a search, then submit keeps it`() =
        runTest {
            coEvery { searchRepository.searchFeeds(any(), any()) } returns Result.success(SearchResults(emptyList(), null, false))
            val vm = newVm()
            advanceUntilIdle()

            vm.beginScopedSearch(SearchTab.FEEDS)
            advanceUntilIdle()
            assertEquals(SearchTab.FEEDS, vm.uiState.value.selectedTab)
            assertFalse(vm.uiState.value.showResults)
            coVerify(exactly = 0) { searchRepository.searchFeeds(any(), any()) }

            vm.submitSearch("art")
            advanceUntilIdle()
            assertEquals(SearchTab.FEEDS, vm.uiState.value.selectedTab)
            coVerify { searchRepository.searchFeeds("art", any()) }
        }

    @Test
    fun `beginScopedSearch resets post-only filters so People is reachable`() =
        runTest {
            val vm = newVm()
            vm.submitSearch("cats", SearchFilters(media = true))
            advanceUntilIdle()
            assertFalse(SearchTab.PEOPLE in vm.uiState.value.visibleTabs)

            vm.beginScopedSearch(SearchTab.PEOPLE)
            advanceUntilIdle()
            assertEquals(SearchTab.PEOPLE, vm.uiState.value.selectedTab)
        }

    @Test
    fun `searchActorsTypeahead trims and falls back to empty on failure`() =
        runTest {
            val alice = TypeaheadProfile("did:plc:a", "alice.bsky.social", "Alice", null)
            coEvery { searchRepository.searchActorsTypeahead("ali", any()) } returns Result.success(listOf(alice))
            coEvery { searchRepository.searchActorsTypeahead("err", any()) } returns Result.failure(IllegalStateException("x"))
            val vm = newVm()

            assertEquals(listOf(alice), vm.searchActorsTypeahead("  ali "))
            assertEquals(emptyList<TypeaheadProfile>(), vm.searchActorsTypeahead("err"))
            assertEquals(emptyList<TypeaheadProfile>(), vm.searchActorsTypeahead("   "))
        }

    @Test
    fun `clearQuery clears query and inputText while preserving selectedTab and filters`() =
        runTest {
            val vm = newVm()
            val filters = SearchFilters(media = true, lang = "en")
            vm.submitSearch("cats", filters)
            advanceUntilIdle()
            vm.selectTab(SearchTab.LATEST)
            advanceUntilIdle()

            vm.clearQuery()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals("", state.query)
            assertEquals("", state.inputText)
            assertEquals(SearchTab.LATEST, state.selectedTab)
            assertEquals(filters, state.filters)
            assertTrue(state.showResults)
        }

    @Test
    fun `clearFilters clears active filters while preserving pinned fixedAuthor`() =
        runTest {
            val handle = SavedStateHandle(mapOf("fixedAuthor" to "did:plc:pinned"))
            val vm =
                SearchViewModel(
                    searchRepository,
                    historyRepository,
                    postShadowManager,
                    postInteractionService,
                    profileRepository,
                    handle,
                )
            vm.submitSearch("cats", SearchFilters(media = true, lang = "fr"))
            advanceUntilIdle()

            vm.clearFilters()
            advanceUntilIdle()

            assertEquals("did:plc:pinned", vm.uiState.value.filters.author)
            assertFalse(vm.uiState.value.filters.media)
            assertEquals(null, vm.uiState.value.filters.lang)
        }

    @Test
    fun `loadMore deduplicates overlapping posts and preserves first-page detected languages`() =
        runTest {
            coEvery { searchRepository.searchPosts("cats", any(), "top", "cursor1") } returns
                Result.success(
                    PostSearchPage(
                        posts = listOf(makePost("at://did:plc:1/post/1"), makePost("at://did:plc:1/post/2")),
                        cursor = "cursor2",
                        hasMore = true,
                        detectedQueryLanguages = listOf("fr"),
                    ),
                )
            val vm = newVm()
            vm.submitSearch("cats")
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(
                listOf("at://did:plc:1/post/1", "at://did:plc:1/post/2"),
                state.topPosts.items.map { it.uri },
            )
            assertEquals("cursor2", state.topPosts.cursor)
            assertTrue(state.topPosts.hasMore)
            assertFalse(state.topPosts.isLoadingMore)
            assertEquals(listOf("ja"), state.detectedLanguages)
        }

    @Test
    fun `people loadMore deduplicates by did and stops on repeated cursor`() =
        runTest {
            coEvery { searchRepository.searchActors("cats", "actor-cursor") } returns
                Result.success(
                    SearchResults(
                        items =
                            listOf(
                                ProfileView("did:plc:1", "user1", "User 1 dup", null, null, false, null, false),
                                ProfileView("did:plc:2", "user2", "User 2", null, null, false, null, false),
                            ),
                        cursor = "actor-cursor",
                        hasMore = true,
                    ),
                )
            val vm = newVm()
            vm.submitSearch("cats", tab = SearchTab.PEOPLE)
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()

            val people = vm.uiState.value.people
            assertEquals(listOf("did:plc:1", "did:plc:2"), people.items.map { it.did })
            assertFalse(people.hasMore)
            assertFalse(people.isLoadingMore)
            coVerify(exactly = 1) { searchRepository.searchActors("cats", "actor-cursor") }
        }

    @Test
    fun `loadMore failure preserves items, records failedCursor, and clears isLoadingMore`() =
        runTest {
            coEvery { searchRepository.searchPosts("cats", any(), "top", "cursor1") } returns
                Result.failure(IllegalStateException("network boom"))
            val vm = newVm()
            vm.submitSearch("cats")
            advanceUntilIdle()

            vm.loadMore()
            advanceUntilIdle()

            val page = vm.uiState.value.topPosts
            assertEquals(listOf("at://did:plc:1/post/1"), page.items.map { it.uri })
            assertEquals("cursor1", page.failedCursor)
            assertEquals("Couldn't search posts", page.error?.title)
            assertFalse(page.isLoadingMore)
            assertFalse(page.isLoading)
        }

    @Test
    fun `canceled loadMore cannot publish error over newer search results`() =
        runTest {
            val releaseOldLoadMore = CompletableDeferred<Unit>()
            coEvery { searchRepository.searchPosts("cats", any(), "top", "cursor1") } coAnswers {
                runCatching { awaitCancellation() }.onFailure {
                    withContext(NonCancellable) { releaseOldLoadMore.await() }
                }
            }
            val vm = newVm()
            vm.submitSearch("cats")
            advanceUntilIdle()

            vm.loadMore()
            runCurrent()
            assertTrue(vm.uiState.value.topPosts.isLoadingMore)

            vm.submitSearch("dogs")
            advanceUntilIdle()
            releaseOldLoadMore.complete(Unit)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals("dogs", state.query)
            assertEquals(null, state.topPosts.error)
            assertEquals(null, state.topPosts.failedCursor)
            assertFalse(state.topPosts.isLoadingMore)
        }
}
