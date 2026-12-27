package blue.catbird.feature.bookmarks

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.BookmarksPage
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkView
import blue.catbird.petrel.generated.AppBskyBookmarkDefsBookmarkViewItemUnion
import blue.catbird.petrel.generated.AppBskyEmbedRecordView
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecord
import blue.catbird.petrel.generated.AppBskyEmbedRecordViewRecordUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.petrel.generated.ComAtprotoRepoStrongRef
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val bookmarkRepository: BookmarkRepository = mockk(relaxed = true)
    private val postInteractionRepository: PostInteractionRepository = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val postShadowManager = PostShadowManager()
    private val moderationEngine = mockk<ModerationEngine>()
    private val preferences = MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
    private val preferencesRepository = mockk<PreferencesRepository>()

    private val postUri = "at://did:plc:test/app.bsky.feed.post/1"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { preferencesRepository.preferences } returns preferences
        every { moderationEngine.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun makePostView(
        uri: String = postUri,
        text: String? = "Test post",
    ): AppBskyFeedDefsPostView {
        val record =
            if (text != null) {
                JsonObject(mapOf("text" to JsonPrimitive(text)))
            } else {
                JsonObject(emptyMap())
            }

        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID("bafytest"),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse("did:plc:test"),
                    handle = Handle("test.bsky.social"),
                    displayName = "Test User",
                ),
            record = record,
            replyCount = 0,
            repostCount = 0,
            likeCount = 5,
            quoteCount = 0,
            indexedAt = ATProtocolDate("2024-01-01T00:00:00Z"),
            viewer =
                AppBskyFeedDefsViewerState(
                    repost = null,
                    like = null,
                    bookmarked = null,
                ),
        )
    }

    @Test
    fun `loads bookmarks on init and maps to posts`() =
        runTest {
            val postView = makePostView(postUri)
            val bookmarkView =
                AppBskyBookmarkDefsBookmarkView(
                    subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID("bafytest")),
                    item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(postView),
                )
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns
                Result.success(
                    BookmarksPage(items = listOf(bookmarkView), cursor = "cursor1"),
                )
            coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)

            val viewModel =
                BookmarksViewModel(
                    bookmarkRepository = bookmarkRepository,
                    postInteractionRepository = postInteractionRepository,
                    postInteractionService = postInteractionService,
                    postShadowManager = postShadowManager,
                    preferencesRepository = preferencesRepository,
                    moderationEngine = moderationEngine,
                )
            advanceUntilIdle()

            assertEquals(1, viewModel.uiState.value.posts.size)
            assertEquals(
                postUri,
                viewModel.uiState.value.posts[0]
                    .uri,
            )
            assertEquals("cursor1", viewModel.uiState.value.cursor)
        }

    @Test
    fun `toggleLike in BookmarksViewModel calls postInteractionRepository`() =
        runTest {
            val postView = makePostView(postUri)
            val bookmarkView =
                AppBskyBookmarkDefsBookmarkView(
                    subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID("bafytest")),
                    item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(postView),
                )
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns
                Result.success(
                    BookmarksPage(items = listOf(bookmarkView), cursor = null),
                )
            coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)

            val viewModel =
                BookmarksViewModel(
                    bookmarkRepository = bookmarkRepository,
                    postInteractionRepository = postInteractionRepository,
                    postInteractionService = postInteractionService,
                    postShadowManager = postShadowManager,
                    preferencesRepository = preferencesRepository,
                    moderationEngine = moderationEngine,
                )
            advanceUntilIdle()

            val post = viewModel.uiState.value.posts[0]
            viewModel.toggleLike(post)
            advanceUntilIdle()

            coVerify { postInteractionRepository.toggleLike(any()) }
        }

    @Test
    fun `toggleRepost in BookmarksViewModel calls postInteractionRepository`() =
        runTest {
            val postView = makePostView(postUri)
            val bookmarkView =
                AppBskyBookmarkDefsBookmarkView(
                    subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(postUri), cid = CID("bafytest")),
                    item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(postView),
                )
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns
                Result.success(
                    BookmarksPage(items = listOf(bookmarkView), cursor = null),
                )
            coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)

            val viewModel =
                BookmarksViewModel(
                    bookmarkRepository = bookmarkRepository,
                    postInteractionRepository = postInteractionRepository,
                    postInteractionService = postInteractionService,
                    postShadowManager = postShadowManager,
                    preferencesRepository = preferencesRepository,
                    moderationEngine = moderationEngine,
                )
            advanceUntilIdle()

            val post = viewModel.uiState.value.posts[0]
            viewModel.toggleRepost(post)
            advanceUntilIdle()

            coVerify { postInteractionRepository.toggleRepost(any()) }
        }

    private fun bookmarkView(uri: String) =
        AppBskyBookmarkDefsBookmarkView(
            subject = ComAtprotoRepoStrongRef(uri = ATProtocolURI(uri), cid = CID("bafytest")),
            item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(makePostView(uri)),
        )

    private fun uri(i: Int) = "at://did:plc:test/app.bsky.feed.post/$i"

    private fun page(
        range: IntRange,
        cursor: String?,
    ) = Result.success(BookmarksPage(items = range.map { bookmarkView(uri(it)) }, cursor = cursor))

    private fun newViewModel(): BookmarksViewModel {
        coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)
        return BookmarksViewModel(
            bookmarkRepository = bookmarkRepository,
            postInteractionRepository = postInteractionRepository,
            postInteractionService = postInteractionService,
            postShadowManager = postShadowManager,
            preferencesRepository = preferencesRepository,
            moderationEngine = moderationEngine,
        )
    }

    /**
     * Mirrors BookmarkRepositoryImpl.toggle: optimistic shadow flip from the merged state, then
     * rollback on failure. [gate] holds the network call open so tests can see the optimistic state.
     */
    private fun stubToggle(
        fail: Boolean,
        gate: CompletableDeferred<Unit>? = null,
    ) {
        coEvery { postInteractionService.toggleBookmark(any()) } coAnswers {
            val post = firstArg<FeedPost>()
            val before = postShadowManager.shadow(post.uri)?.bookmarked
            val target = !(postShadowManager.mergeInto(post)?.isBookmarked ?: post.isBookmarked)
            postShadowManager.update(post.uri) { it.copy(bookmarked = target) }
            gate?.await()
            if (fail) {
                postShadowManager.update(post.uri) { it.copy(bookmarked = before) }
                Result.failure(IllegalStateException("deleteBookmark failed: HTTP 500"))
            } else {
                Result.success(Unit)
            }
        }
    }

    @Test
    fun `fetched bookmarks are marked bookmarked even when viewer omits it`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns page(1..2, null)
            val viewModel = newViewModel()
            advanceUntilIdle()

            assertTrue(
                viewModel.uiState.value.posts
                    .all { it.isBookmarked },
            )
        }

    @Test
    fun `removeBookmark removes post immediately and offers undo on success`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns page(1..3, null)
            val gate = CompletableDeferred<Unit>()
            stubToggle(fail = false, gate = gate)
            val viewModel = newViewModel()
            advanceUntilIdle()

            val target = viewModel.uiState.value.posts[1]
            viewModel.removeBookmark(target)
            advanceUntilIdle()
            // Network still in flight: the post is already gone.
            assertEquals(
                listOf(uri(1), uri(3)),
                viewModel.uiState.value.posts
                    .map { it.uri },
            )
            assertNull(viewModel.uiState.value.recentlyRemoved)

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                listOf(uri(1), uri(3)),
                viewModel.uiState.value.posts
                    .map { it.uri },
            )
            assertEquals(
                uri(2),
                viewModel.uiState.value.recentlyRemoved
                    ?.uri,
            )
            coVerify(exactly = 1) { postInteractionService.toggleBookmark(match { it.uri == uri(2) && it.isBookmarked }) }
        }

    @Test
    fun `removeBookmark failure rolls the post back and surfaces the error`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns page(1..3, null)
            stubToggle(fail = true)
            val viewModel = newViewModel()
            advanceUntilIdle()

            viewModel.removeBookmark(viewModel.uiState.value.posts[1])
            advanceUntilIdle()

            assertEquals(
                listOf(uri(1), uri(2), uri(3)),
                viewModel.uiState.value.posts
                    .map { it.uri },
            )
            assertTrue(
                viewModel.uiState.value.posts
                    .all { it.isBookmarked },
            )
            val errorMessage = viewModel.uiState.value.error
            assertEquals(
                UiErrorMapper.map(RuntimeException("deleteBookmark failed: HTTP 500")).message,
                errorMessage,
            )
            assertFalse(errorMessage!!.contains("HTTP 500"))
            assertNull(viewModel.uiState.value.recentlyRemoved)
        }

    @Test
    fun `undoRemove restores the post in place and a repeat remove is ignored`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(any(), any()) } returns page(1..3, null)
            stubToggle(fail = false)
            val viewModel = newViewModel()
            advanceUntilIdle()

            val target = viewModel.uiState.value.posts[1]
            viewModel.removeBookmark(target)
            advanceUntilIdle()
            // Second remove while already removed must not toggle (which would re-add).
            viewModel.removeBookmark(target)
            advanceUntilIdle()
            coVerify(exactly = 1) { postInteractionService.toggleBookmark(any()) }

            viewModel.consumeRemoval()
            viewModel.undoRemove(target)
            advanceUntilIdle()

            assertEquals(
                listOf(uri(1), uri(2), uri(3)),
                viewModel.uiState.value.posts
                    .map { it.uri },
            )
            coVerify(exactly = 1) { postInteractionService.toggleBookmark(match { it.uri == uri(2) && !it.isBookmarked }) }
            assertNull(viewModel.uiState.value.recentlyRemoved)
        }

    @Test
    fun `loadMore appends next page and stops at end of list`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns page(1..50, "c1")
            coEvery { bookmarkRepository.getBookmarks("c1", any()) } returns page(50..60, null)
            val viewModel = newViewModel()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.hasMore)

            viewModel.loadMore()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(60, state.posts.size)
            assertEquals(
                60,
                state.posts
                    .map { it.uri }
                    .distinct()
                    .size,
            )
            assertFalse(state.hasMore)
            assertFalse(state.isLoadingMore)

            viewModel.loadMore()
            advanceUntilIdle()
            coVerify(exactly = 1) { bookmarkRepository.getBookmarks("c1", any()) }
            coVerify(exactly = 2) { bookmarkRepository.getBookmarks(any(), any()) }
        }

    @Test
    fun `rapid loadMore calls fetch the next page only once`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns page(1..50, "c1")
            coEvery { bookmarkRepository.getBookmarks("c1", any()) } returns page(51..100, "c2")
            val viewModel = newViewModel()
            advanceUntilIdle()

            viewModel.loadMore()
            viewModel.loadMore()
            viewModel.loadMore()
            advanceUntilIdle()

            coVerify(exactly = 1) { bookmarkRepository.getBookmarks("c1", any()) }
            assertEquals(100, viewModel.uiState.value.posts.size)
            assertEquals("c2", viewModel.uiState.value.cursor)
        }

    @Test
    fun `loadMore failure keeps loaded posts and allows retry`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns page(1..50, "c1")
            coEvery { bookmarkRepository.getBookmarks("c1", any()) } returns
                Result.failure(IllegalStateException("boom")) andThen page(51..52, null)
            val viewModel = newViewModel()
            advanceUntilIdle()

            viewModel.loadMore()
            advanceUntilIdle()
            assertEquals(50, viewModel.uiState.value.posts.size)
            assertEquals(BookmarkLoadFailure.More, viewModel.uiState.value.loadFailure)
            assertEquals("c1", viewModel.uiState.value.cursor)

            viewModel.loadMore()
            advanceUntilIdle()
            assertEquals(52, viewModel.uiState.value.posts.size)
            assertNull(viewModel.uiState.value.loadFailure)
        }

    @Test
    fun `refresh replaces list and resets cursor`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns page(1..50, "c1") andThen page(7..8, null)
            val viewModel = newViewModel()
            advanceUntilIdle()

            viewModel.refresh()
            advanceUntilIdle()

            assertEquals(
                listOf(uri(7), uri(8)),
                viewModel.uiState.value.posts
                    .map { it.uri },
            )
            assertFalse(viewModel.uiState.value.isRefreshing)
            assertFalse(viewModel.uiState.value.hasMore)
        }

    @Test
    fun `initial retry succeeds and later refresh failure retains posts and cursor`() =
        runTest {
            val failure = Result.failure<BookmarksPage>(IllegalStateException("Offline"))
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns failure andThen page(3..6, "next") andThen failure
            val vm = newViewModel()
            advanceUntilIdle()
            assertEquals(BookmarkLoadFailure.Refresh, vm.uiState.value.loadFailure)
            assertFalse(vm.uiState.value.isLoading)
            vm.refresh()
            advanceUntilIdle()
            assertNull(vm.uiState.value.loadFailure)
            val loaded = vm.uiState.value
            vm.refresh()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.loadError)
            assertEquals(
                loaded.copy(
                    loadFailure = BookmarkLoadFailure.Refresh,
                    loadError = vm.uiState.value.loadError,
                ),
                vm.uiState.value,
            )
        }

    @Test
    fun `refresh supersedes an initial request even when cancellation is returned as a failure`() =
        runTest {
            val pending = CompletableDeferred<Unit>()
            coEvery { bookmarkRepository.getBookmarks(null, any()) } coAnswers {
                runCatching { pending.await() }.fold(
                    onSuccess = { page(1..2, "old") },
                    onFailure = { Result.failure(it) },
                )
            } andThen page(3..4, "new")
            val vm = newViewModel()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isLoading)
            vm.refresh()
            advanceUntilIdle()
            pending.complete(Unit)
            advanceUntilIdle()
            assertEquals("new", vm.uiState.value.cursor)
            assertNull(vm.uiState.value.loadFailure)
            assertEquals(
                listOf(uri(3), uri(4)),
                vm.uiState.value.posts
                    .map { it.uri },
            )
        }

    @Test
    fun `repeated cursor does not loop or duplicate posts`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns page(1..3, "c1")
            coEvery { bookmarkRepository.getBookmarks("c1", any()) } returns page(3..4, "c1")
            val vm = newViewModel()
            advanceUntilIdle()
            vm.loadMore()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.hasMore)
            assertEquals(
                (1..4).map { uri(it) },
                vm.uiState.value.posts
                    .map { it.uri },
            )
        }

    @Test
    fun `filter matches post author and handle in saved order`() =
        runTest {
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns page(1..3, null)
            val vm = newViewModel()
            advanceUntilIdle()
            val rows = vm.uiState.value.posts
            val posts =
                listOf(
                    rows[1].copy(text = "a sparrow"),
                    rows[2].copy(author = rows[2].author.copy(displayName = "Sparrow")),
                    rows[0].copy(author = rows[0].author.copy(displayName = null, handle = "sparrow.example")),
                )
            assertEquals(posts, posts.matchingBookmarks("  SPARROW "))
            assertEquals(posts, posts.matchingBookmarks(" "))
            assertEquals(listOf(posts.last()), posts.matchingBookmarks("@sparrow"))
            assertTrue(posts.matchingBookmarks("owL").isEmpty())
        }

    @Test
    fun quoteVisibilityRechecksLocallyWithoutChangingTheOriginalBookmarks() =
        runTest {
            val source = makePostView(uri(2), "Quayside")
            val quoted =
                AppBskyEmbedRecordViewRecord(
                    uri = source.uri,
                    cid = source.cid,
                    author = source.author,
                    value = source.record,
                    indexedAt = source.indexedAt,
                )
            val embed =
                AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedRecordView(
                    AppBskyEmbedRecordView(AppBskyEmbedRecordViewRecordUnion.ViewRecord(quoted)),
                )
            val view = makePostView().copy(embed = embed)
            val row = bookmarkView(postUri).copy(item = AppBskyBookmarkDefsBookmarkViewItemUnion.PostView(view))
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returns Result.success(BookmarksPage(listOf(row), null))
            val vm = newViewModel()
            advanceUntilIdle()

            fun matches(text: String) = vm.uiState.value.run { posts.matchingBookmarks(text, searchFields) }

            assertEquals(1, matches("quayside").size)
            every { moderationEngine.moderatePost(match { it.uri == uri(2) }) } returns
                ModerationDecision(listOf(ModerationCause.HiddenPost), false)
            val prefs = preferences.value
            preferences.value = prefs.copy(moderationPrefs = prefs.moderationPrefs.copy(hiddenPosts = setOf(uri(2))))
            advanceUntilIdle()
            assertTrue(matches("quayside").isEmpty())
            assertEquals(1, matches("test post").size)
            every { moderationEngine.moderatePost(any()) } returns ModerationDecision(listOf(ModerationCause.BlockedBy), false)
            preferences.value = prefs
            advanceUntilIdle()
            assertTrue(matches("test post").isEmpty())
            assertEquals(1, matches("").size)
            coVerify(exactly = 1) { bookmarkRepository.getBookmarks(any(), any()) }
        }

    @Test
    fun `initial load failure surfaces UiError without leaking raw exception and recovers on refresh`() =
        runTest {
            val row = bookmarkView(postUri)
            coEvery { bookmarkRepository.migrateLocalBookmarksIfNeeded() } returns Result.success(0)
            coEvery { bookmarkRepository.getBookmarks(null, any()) } returnsMany
                listOf(
                    Result.failure(SocketTimeoutException("Read timed out internal-host=10.1.2.3")),
                    Result.success(BookmarksPage(listOf(row), null)),
                )

            val vm = newViewModel()
            advanceUntilIdle()

            val failedState = vm.uiState.value
            val loadError = failedState.loadError
            assertNotNull(loadError)
            assertEquals(UiError.Kind.TIMEOUT, loadError!!.kind)
            assertTrue(loadError.isRetryable)
            assertFalse(loadError.message.contains("SocketTimeoutException"))
            assertFalse(loadError.message.contains("10.1.2.3"))
            assertTrue(failedState.posts.isEmpty())

            vm.refresh()
            advanceUntilIdle()

            val recovered = vm.uiState.value
            assertNull(recovered.loadError)
            assertNull(recovered.error)
            assertEquals(1, recovered.posts.size)
        }
}
