package blue.catbird.ui.feed

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.FeedRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.*
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.feature.home.FeedViewModel
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.petrel.generated.*
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Ignore
import org.junit.Test

/**
 * Tests for [blue.catbird.feature.home.FeedViewModel].
 *
 * Repaired for the Apr 2026 M3 Expressive rebuild (N12): the pre-rebuild
 * FeedViewModel (FeedStateStore/slices/getPostViewModel/optimistic like &
 * repost toggles) was moved to _trash; the rebuilt VM exposes a single
 * data-class FeedUiState (posts/cursor/isLoading/error) with
 * refresh()/loadMore(). Pagination is cursor-based (hasMore == cursor != null).
 * Optimistic interaction tests are @Ignore'd until that layer is rebuilt.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FeedViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepository: FakeFeedRepository
  private lateinit var profileRepository: ProfileRepository
  private lateinit var atProtoClient: ATProtoClient
  private lateinit var postInteractionRepository: PostInteractionRepository
  private lateinit var postInteractionService: PostInteractionService
  private lateinit var postShadowManager: PostShadowManager
  private lateinit var preferencesRepository: PreferencesRepository
  private lateinit var bookmarkRepository: BookmarkRepository
  private lateinit var viewModel: FeedViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    fakeRepository = FakeFeedRepository()
    profileRepository = mockk(relaxed = true)
    // Unauthenticated client: loadUserAvatar() short-circuits, so the
    // profile repository is never touched in these tests.
    atProtoClient = mockk { every { getDid() } returns null }
    postInteractionRepository = mockk(relaxed = true)
    postInteractionService = mockk(relaxed = true)
    postShadowManager = PostShadowManager()
    bookmarkRepository = mockk(relaxed = true)
    // Filter toggles all off — no post-fetch filtering in these tests.
    preferencesRepository = mockk(relaxed = true) {
      every { preferences } returns kotlinx.coroutines.flow.MutableStateFlow(PreferencesMapper.LOGGED_OUT_DEFAULTS)
    }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): FeedViewModel {
    return FeedViewModel(
      fakeRepository, profileRepository, atProtoClient, postInteractionRepository, postInteractionService, postShadowManager, preferencesRepository, bookmarkRepository,
    ).also { viewModel = it }
  }

  // ── Loading ──────────────────────────────────────────────────────────

  @Test
  fun `initial load populates posts from timeline`() = runTest {
    val posts = listOf(makeFeedPost("1"), makeFeedPost("2"))
    fakeRepository.timelineResult = FeedState.Success(posts, cursor = "c1", hasMore = true)

    viewModel = createViewModel()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertNull(state.error)
    assertEquals(2, state.posts.size)
    // hasMore is expressed as a non-null cursor in the rebuilt VM
    assertEquals("c1", state.cursor)
  }

  @Test
  fun `error state is emitted on failure`() = runTest {
    fakeRepository.timelineResult = FeedState.Error("Network error")

    viewModel = createViewModel()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertEquals("Network error", state.error)
  }

  // ── Refresh ──────────────────────────────────────────────────────────

  @Test
  fun `refresh replaces posts`() = runTest {
    fakeRepository.timelineResult =
      FeedState.Success(listOf(makeFeedPost("1")), cursor = null, hasMore = false)

    viewModel = createViewModel()
    advanceUntilIdle()

    fakeRepository.timelineResult =
      FeedState.Success(listOf(makeFeedPost("new1"), makeFeedPost("new2")), cursor = null, hasMore = false)

    viewModel.refresh()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(2, state.posts.size)
    assertEquals("at://test/post/new1", state.posts[0].uri)
  }

  // ── Pagination ───────────────────────────────────────────────────────

  @Test
  fun `loadMore appends posts`() = runTest {
    fakeRepository.timelineResult =
      FeedState.Success(listOf(makeFeedPost("1")), cursor = "c1", hasMore = true)

    viewModel = createViewModel()
    advanceUntilIdle()

    fakeRepository.timelineResult =
      FeedState.Success(listOf(makeFeedPost("2")), cursor = null, hasMore = false)

    viewModel.loadMore()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(2, state.posts.size)
    // End of feed: cursor exhausted
    assertNull(state.cursor)
  }

  @Test
  fun `loadMore is no-op when no more data`() = runTest {
    fakeRepository.timelineResult =
      FeedState.Success(listOf(makeFeedPost("1")), cursor = null, hasMore = false)

    viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.loadMore()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(1, state.posts.size)
  }

  // ── Optimistic interactions (removed from rebuilt VM) ────────────────

  @Ignore("Optimistic like toggle (onLikeToggle/getPostViewModel) removed with pre-rebuild FeedViewModel; not yet rebuilt in feature.home — 2026-06-09, N12")
  @Test
  fun `onLikeToggle optimistically likes post`() {
    // Original assertions (pre-rebuild VM):
    // viewModel.onLikeToggle(post); vm = viewModel.getPostViewModel(post)
    // assertTrue(vm.isLiked); assertEquals(6, vm.likeCount)
  }

  @Ignore("Optimistic like toggle (onLikeToggle/getPostViewModel) removed with pre-rebuild FeedViewModel; not yet rebuilt in feature.home — 2026-06-09, N12")
  @Test
  fun `onLikeToggle reverts on failure`() {
    // Original assertions (pre-rebuild VM):
    // likeResult = failure; viewModel.onLikeToggle(post)
    // assertFalse(vm.isLiked); assertEquals(5, vm.likeCount)
  }

  @Ignore("Optimistic repost toggle removed with pre-rebuild FeedViewModel; not yet rebuilt in feature.home — 2026-06-09, N12")
  @Test
  fun `onRepostToggle optimistically reposts`() {
    // Original assertions (pre-rebuild VM):
    // viewModel.onRepostToggle(post)
    // assertTrue(vm.isReposted); assertEquals(4, vm.repostCount)
  }

  @Ignore("onDeletePost/slices removed with pre-rebuild FeedViewModel (slice-based feed state); not yet rebuilt in feature.home — 2026-06-09, N12")
  @Test
  fun `onDeletePost removes post from slices`() {
    // Original assertions (pre-rebuild VM):
    // viewModel.onDeletePost(post1)
    // slices.flatMap { it.items }.size == 1, remaining uri == at://test/post/2
  }

  // ── Helpers ──────────────────────────────────────────────────────────

  private fun makeFeedPost(
    id: String,
    isLiked: Boolean = false,
    isReposted: Boolean = false,
    likeCount: Int = 0,
    repostCount: Int = 0,
  ) = FeedPost(
    uri = "at://test/post/$id",
    cid = "cid-$id",
    author = FeedAuthor(
      did = "did:plc:test",
      handle = "test.bsky.social",
      displayName = "Test User",
      avatarUrl = null,
    ),
    text = "Post $id text",
    indexedAt = "2024-01-01T00:00:00.000Z",
    replyCount = 0,
    repostCount = repostCount,
    likeCount = likeCount,
    quoteCount = 0,
    isLiked = isLiked,
    isReposted = isReposted,
    isBookmarked = false,
    likeUri = if (isLiked) "at://like/$id" else null,
    repostUri = if (isReposted) "at://repost/$id" else null,
    embed = null,
    labels = emptyList(),
    reason = null,
    reply = null,
  )
}

// ---------------------------------------------------------------------------
// Fake repository for unit tests
// ---------------------------------------------------------------------------

private class FakeFeedRepository : FeedRepository {
  var timelineResult: FeedState = FeedState.Loading
  var savedFeedsResult: Result<List<SavedFeed>> = Result.success(emptyList())
  var likeResult: Result<String> = Result.success("")
  var unlikeResult: Result<Unit> = Result.success(Unit)
  var repostResult: Result<String> = Result.success("")
  var deleteRepostResult: Result<Unit> = Result.success(Unit)
  var deleteResult: Result<Unit> = Result.success(Unit)

  override fun getFeed(descriptor: FeedDescriptor, cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }
  override suspend fun peekLatest(descriptor: FeedDescriptor): FeedPost? = null
  override fun getTimeline(cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }

  override fun getCustomFeed(feedUri: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }

  override fun getAuthorFeed(actor: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }

    override fun observeSavedFeeds(): Flow<List<SavedFeed>> = flowOf(emptyList())
  override suspend fun getSavedFeeds(): Result<List<SavedFeed>> = savedFeedsResult
  override suspend fun likePost(uri: String, cid: String): Result<String> = likeResult
  override suspend fun unlikePost(likeUri: String): Result<Unit> = unlikeResult
  override suspend fun repost(uri: String, cid: String): Result<String> = repostResult
  override suspend fun deleteRepost(repostUri: String): Result<Unit> = deleteRepostResult
  override suspend fun deletePost(uri: String): Result<Unit> = deleteResult

  var feedGeneratorResult: Result<AppBskyFeedDefsGeneratorView> = Result.failure(Exception("Not implemented"))
  var popularFeedGeneratorsResult: Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>> = Result.success(emptyList<AppBskyFeedDefsGeneratorView>() to null)

  override suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView> = feedGeneratorResult
  override suspend fun getPopularFeedGenerators(limit: Int, cursor: String?): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>> = popularFeedGeneratorsResult
}
