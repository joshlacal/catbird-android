package blue.catbird.feature.profile

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.PostSearchPage
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.search.SearchFilters
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSearchViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val postShadowManager: PostShadowManager = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)

    private val testDid = "did:plc:alice123"
    private val testHandle = "alice.bsky.social"

    private fun makePost(uri: String): FeedPost =
        FeedPost(
            uri = uri,
            cid = "cid-$uri",
            author = FeedAuthor(testDid, testHandle, "Alice", null),
            text = "Post $uri",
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

    private fun makeProfile(): ProfileDetailed =
        ProfileDetailed(
            did = testDid,
            handle = testHandle,
            displayName = "Alice",
            description = null,
            avatarUrl = null,
            bannerUrl = null,
            followersCount = 10,
            followsCount = 5,
            postsCount = 20,
        )

    private fun makePage(
        posts: List<FeedPost>,
        cursor: String? = null,
        hasMore: Boolean = false,
    ): PostSearchPage =
        PostSearchPage(
            posts = posts,
            cursor = cursor,
            hasMore = hasMore,
            detectedQueryLanguages = emptyList(),
        )

    private fun createViewModel(): ProfileSearchViewModel =
        ProfileSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("did" to testDid)),
            searchRepository = searchRepository,
            profileRepository = profileRepository,
            postShadowManager = postShadowManager,
            postInteractionService = postInteractionService,
        )

    private fun TestScope.collectUiState(vm: ProfileSearchViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { postShadowManager.revision } returns MutableStateFlow(0L)
        every { postShadowManager.mergeInto(any()) } answers { firstArg() }
        coEvery { profileRepository.getProfile(testDid) } returns Result.success(makeProfile())
        coEvery { searchRepository.searchPosts(any(), any(), any(), any()) } returns
            Result.success(
                makePage(
                    posts = listOf(makePost("at://$testDid/app.bsky.feed.post/1")),
                    cursor = "cursor-1",
                    hasMore = true,
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `debounced search forwards top sort by default with resolved author handle`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceTimeBy(150)
            coVerify(exactly = 0) { searchRepository.searchPosts(any(), any(), any(), any()) }

            advanceTimeBy(200)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                searchRepository.searchPosts(
                    query = "cats",
                    filters = SearchFilters(author = testHandle),
                    sort = "top",
                    cursor = null,
                )
            }
            val state = vm.uiState.value
            assertEquals(ProfileSearchSort.TOP, state.sort)
            assertEquals(1, state.results.size)
            assertEquals("cursor-1", state.cursor)
            assertTrue(state.hasMore)
            assertFalse(state.isInitial)
            assertNull(state.error)
        }

    @Test
    fun `onSortChanged forwards latest and top sort values and clears stale results and cursor`() =
        runTest(testDispatcher) {
            val topPost = makePost("at://$testDid/app.bsky.feed.post/top-1")
            val latestPost = makePost("at://$testDid/app.bsky.feed.post/latest-1")
            val latestDeferred = CompletableDeferred<Result<PostSearchPage>>()

            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returns Result.success(makePage(posts = listOf(topPost), cursor = "top-cursor", hasMore = true))
            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "latest", null)
            } coAnswers { latestDeferred.await() }

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceUntilIdle()
            assertEquals(listOf(topPost), vm.uiState.value.results)
            assertEquals("top-cursor", vm.uiState.value.cursor)

            vm.onSortChanged(ProfileSearchSort.LATEST)
            runCurrent()

            // Stale results and cursor from the prior sort are cleared immediately while loading.
            val loadingState = vm.uiState.value
            assertEquals(ProfileSearchSort.LATEST, loadingState.sort)
            assertTrue(loadingState.results.isEmpty())
            assertNull(loadingState.cursor)
            assertTrue(loadingState.isLoading)

            latestDeferred.complete(
                Result.success(makePage(posts = listOf(latestPost), cursor = "latest-cursor", hasMore = false)),
            )
            advanceUntilIdle()

            assertEquals(listOf(latestPost), vm.uiState.value.results)
            assertEquals("latest-cursor", vm.uiState.value.cursor)
            assertFalse(vm.uiState.value.hasMore)
            coVerify(exactly = 1) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "latest", null)
            }

            // Switching back to TOP re-queries with sort = "top" and cursor = null.
            vm.onSortChanged(ProfileSearchSort.TOP)
            advanceUntilIdle()
            assertEquals(ProfileSearchSort.TOP, vm.uiState.value.sort)
            assertEquals(listOf(topPost), vm.uiState.value.results)
            coVerify(exactly = 2) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            }
        }

    @Test
    fun `onSortChanged cancels pending debounced search so prior sort does not fire`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceTimeBy(100)
            vm.onSortChanged(ProfileSearchSort.LATEST)
            advanceUntilIdle()

            coVerify(exactly = 0) {
                searchRepository.searchPosts("cats", any(), "top", any())
            }
            coVerify(exactly = 1) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "latest", null)
            }
        }

    @Test
    fun `initial search failure maps to UiError and retry recovers`() =
        runTest(testDispatcher) {
            val recoveredPost = makePost("at://$testDid/app.bsky.feed.post/recovered")
            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returnsMany
                listOf(
                    Result.failure(UnknownHostException("offline")),
                    Result.success(makePage(posts = listOf(recoveredPost), cursor = null, hasMore = false)),
                )

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceUntilIdle()

            val errorState = vm.uiState.value
            assertNotNull(errorState.error)
            assertEquals(UiError.Kind.OFFLINE, errorState.error?.kind)
            assertTrue(errorState.error?.isRetryable == true)
            assertFalse(errorState.failedLoadMore)
            assertTrue(errorState.results.isEmpty())

            vm.retry()
            advanceUntilIdle()

            val recoveredState = vm.uiState.value
            assertNull(recoveredState.error)
            assertFalse(recoveredState.failedLoadMore)
            assertEquals(listOf(recoveredPost), recoveredState.results)
            coVerify(exactly = 2) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            }
        }

    @Test
    fun `auth failure maps to non-retryable AUTH UiError`() =
        runTest(testDispatcher) {
            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returns Result.failure(GatewayException.SessionExpired())

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceUntilIdle()

            val error = vm.uiState.value.error
            assertNotNull(error)
            assertEquals(UiError.Kind.AUTH, error?.kind)
            assertFalse(error?.isRetryable == true)
        }

    @Test
    fun `pagination failure preserves results and retry invokes loadMore with existing cursor`() =
        runTest(testDispatcher) {
            val page1Post = makePost("at://$testDid/app.bsky.feed.post/1")
            val page2Post = makePost("at://$testDid/app.bsky.feed.post/2")

            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returns Result.success(makePage(posts = listOf(page1Post), cursor = "cursor-1", hasMore = true))
            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", "cursor-1")
            } returnsMany
                listOf(
                    Result.failure(UnknownHostException("offline")),
                    Result.success(makePage(posts = listOf(page2Post), cursor = null, hasMore = false)),
                )

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceUntilIdle()
            assertEquals(listOf(page1Post), vm.uiState.value.results)

            vm.loadMore()
            advanceUntilIdle()

            val failedPageState = vm.uiState.value
            assertEquals(listOf(page1Post), failedPageState.results)
            assertEquals("cursor-1", failedPageState.cursor)
            assertTrue(failedPageState.hasMore)
            assertTrue(failedPageState.failedLoadMore)
            assertEquals(UiError.Kind.OFFLINE, failedPageState.error?.kind)

            vm.retry()
            advanceUntilIdle()

            val recoveredState = vm.uiState.value
            assertEquals(listOf(page1Post, page2Post), recoveredState.results)
            assertNull(recoveredState.error)
            assertFalse(recoveredState.failedLoadMore)
            assertFalse(recoveredState.hasMore)
            coVerify(exactly = 1) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            }
            coVerify(exactly = 2) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", "cursor-1")
            }
        }

    @Test
    fun `clearing query cancels in-flight search and resets error and pagination state`() =
        runTest(testDispatcher) {
            val inFlight = CompletableDeferred<Result<PostSearchPage>>()
            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returns Result.failure(UnknownHostException("offline"))
            coEvery {
                searchRepository.searchPosts("dogs", SearchFilters(author = testHandle), "top", null)
            } coAnswers { inFlight.await() }

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            // First trigger an error state.
            vm.onQueryChanged("cats")
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.error)

            // Start an in-flight search and then clear the query before it completes.
            vm.onQueryChanged("dogs")
            advanceTimeBy(350)
            runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.onQueryChanged("")
            advanceUntilIdle()

            val cleared = vm.uiState.value
            assertTrue(cleared.isInitial)
            assertFalse(cleared.isLoading)
            assertFalse(cleared.isLoadingMore)
            assertNull(cleared.error)
            assertFalse(cleared.failedLoadMore)
            assertNull(cleared.cursor)
            assertFalse(cleared.hasMore)
            assertTrue(cleared.results.isEmpty())
        }

    @Test
    fun `changing query retires prior cursor during debounce window so loadMore cannot reuse it`() =
        runTest(testDispatcher) {
            val catsPost = makePost("at://$testDid/app.bsky.feed.post/cats-1")
            val dogsPost = makePost("at://$testDid/app.bsky.feed.post/dogs-1")

            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returns Result.success(makePage(posts = listOf(catsPost), cursor = "cats-cursor", hasMore = true))
            coEvery {
                searchRepository.searchPosts("dogs", SearchFilters(author = testHandle), "top", null)
            } returns Result.success(makePage(posts = listOf(dogsPost), cursor = "dogs-cursor", hasMore = true))

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceUntilIdle()
            assertEquals(listOf(catsPost), vm.uiState.value.results)
            assertEquals("cats-cursor", vm.uiState.value.cursor)
            assertTrue(vm.uiState.value.hasMore)

            // No-op when query has not changed.
            vm.onQueryChanged("cats")
            runCurrent()
            assertEquals(listOf(catsPost), vm.uiState.value.results)
            assertEquals("cats-cursor", vm.uiState.value.cursor)

            // Changing query immediately clears prior results and retires the old cursor.
            vm.onQueryChanged("dogs")
            runCurrent()

            val pendingState = vm.uiState.value
            assertTrue(pendingState.results.isEmpty())
            assertNull(pendingState.cursor)
            assertFalse(pendingState.hasMore)
            assertNull(pendingState.error)
            assertFalse(pendingState.failedLoadMore)

            // Attempting to loadMore during the 300ms debounce window must not fire with the old cursor.
            vm.loadMore()
            advanceTimeBy(150)
            coVerify(exactly = 0) {
                searchRepository.searchPosts("dogs", any(), any(), "cats-cursor")
            }
            coVerify(exactly = 0) {
                searchRepository.searchPosts("dogs", any(), any(), any())
            }

            advanceUntilIdle()

            assertEquals(listOf(dogsPost), vm.uiState.value.results)
            assertEquals("dogs-cursor", vm.uiState.value.cursor)
            coVerify(exactly = 1) {
                searchRepository.searchPosts("dogs", SearchFilters(author = testHandle), "top", null)
            }
            coVerify(exactly = 0) {
                searchRepository.searchPosts("dogs", any(), any(), "cats-cursor")
            }
        }

    @Test
    fun `pagination deduplicates overlapping posts and stops when cursor repeats`() =
        runTest(testDispatcher) {
            val post1 = makePost("at://$testDid/app.bsky.feed.post/1")
            val post2 = makePost("at://$testDid/app.bsky.feed.post/2")
            val post3 = makePost("at://$testDid/app.bsky.feed.post/3")

            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", null)
            } returns Result.success(makePage(posts = listOf(post1, post2), cursor = "cursor-1", hasMore = true))
            coEvery {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", "cursor-1")
            } returns Result.success(makePage(posts = listOf(post2, post3), cursor = "cursor-1", hasMore = true))

            val vm = createViewModel()
            collectUiState(vm)
            advanceUntilIdle()

            vm.onQueryChanged("cats")
            advanceUntilIdle()
            assertEquals(listOf(post1, post2), vm.uiState.value.results)
            assertTrue(vm.uiState.value.hasMore)

            vm.loadMore()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(listOf(post1, post2, post3), state.results)
            assertFalse(state.hasMore)
            assertFalse(state.canLoadMore)

            // Subsequent loadMore is a no-op because repeated cursor retired hasMore.
            vm.loadMore()
            advanceUntilIdle()
            coVerify(exactly = 1) {
                searchRepository.searchPosts("cats", SearchFilters(author = testHandle), "top", "cursor-1")
            }
        }
}
