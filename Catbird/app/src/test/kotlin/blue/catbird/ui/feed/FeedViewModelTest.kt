package blue.catbird.ui.feed

import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.model.*
import blue.catbird.services.feed.FeedStateStore
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.moderation.ContentFilterService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepository: FakeFeedRepository
  private lateinit var postShadowManager: PostShadowManager
  private lateinit var feedStateStore: FeedStateStore
  private lateinit var sessionManager: SessionManager
  private lateinit var viewModel: FeedViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    fakeRepository = FakeFeedRepository()
    postShadowManager = PostShadowManager()
    feedStateStore = FeedStateStore(
      feedRepository = fakeRepository,
      contentFilterService = ContentFilterService(),
      postShadowManager = postShadowManager,
    )
    sessionManager = mockk<SessionManager>(relaxed = true)
    every { sessionManager.getSession() } returns SessionData(
      did = "did:plc:test",
      accessToken = null,
      refreshToken = null,
      gatewaySessionId = null,
      email = null,
      handle = "test.bsky.social",
    )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): FeedViewModel {
    return FeedViewModel(feedStateStore, fakeRepository, postShadowManager, sessionManager)
  }

  // ── Loading ──────────────────────────────────────────────────────────

  @Test
  fun `initial state is Loading then transitions to Success`() = runTest {
    val posts = listOf(makeFeedPost("1"), makeFeedPost("2"))
    fakeRepository.timelineResult = FeedState.Success(posts, cursor = "c1", hasMore = true)

    viewModel = createViewModel()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state is FeedUiState.Success)
    assertEquals(2, (state as FeedUiState.Success).posts.size)
    assertTrue(state.hasMore)
  }

  @Test
  fun `error state is emitted on failure`() = runTest {
    fakeRepository.timelineResult = FeedState.Error("Network error")

    viewModel = createViewModel()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state is FeedUiState.Error)
    assertEquals("Network error", (state as FeedUiState.Error).message)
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

    val state = viewModel.uiState.value as FeedUiState.Success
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

    val state = viewModel.uiState.value as FeedUiState.Success
    assertEquals(2, state.posts.size)
    assertFalse(state.hasMore)
  }

  @Test
  fun `loadMore is no-op when no more data`() = runTest {
    fakeRepository.timelineResult =
      FeedState.Success(listOf(makeFeedPost("1")), cursor = null, hasMore = false)

    viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.loadMore()
    advanceUntilIdle()

    val state = viewModel.uiState.value as FeedUiState.Success
    assertEquals(1, state.posts.size)
  }

  // ── Optimistic like ──────────────────────────────────────────────────

  @Test
  fun `onLikeToggle optimistically likes post`() = runTest {
    val post = makeFeedPost("1", isLiked = false, likeCount = 5)
    fakeRepository.timelineResult =
      FeedState.Success(listOf(post), cursor = null, hasMore = false)
    fakeRepository.likeResult = Result.success("at://like/uri")

    viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.onLikeToggle(post)
    advanceUntilIdle()

    val vm = viewModel.getPostViewModel(post)
    assertTrue(vm.isLiked)
    assertEquals(6, vm.likeCount)
  }

  @Test
  fun `onLikeToggle reverts on failure`() = runTest {
    val post = makeFeedPost("1", isLiked = false, likeCount = 5)
    fakeRepository.timelineResult =
      FeedState.Success(listOf(post), cursor = null, hasMore = false)
    fakeRepository.likeResult = Result.failure(RuntimeException("fail"))

    viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.onLikeToggle(post)
    advanceUntilIdle()

    val vm = viewModel.getPostViewModel(post)
    assertFalse(vm.isLiked)
    assertEquals(5, vm.likeCount)
  }

  // ── Optimistic repost ────────────────────────────────────────────────

  @Test
  fun `onRepostToggle optimistically reposts`() = runTest {
    val post = makeFeedPost("1", isReposted = false, repostCount = 3)
    fakeRepository.timelineResult =
      FeedState.Success(listOf(post), cursor = null, hasMore = false)
    fakeRepository.repostResult = Result.success("at://repost/uri")

    viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.onRepostToggle(post)
    advanceUntilIdle()

    val vm = viewModel.getPostViewModel(post)
    assertTrue(vm.isReposted)
    assertEquals(4, vm.repostCount)
  }

  // ── Delete post ──────────────────────────────────────────────────────

  @Test
  fun `onDeletePost removes post from slices`() = runTest {
    val post1 = makeFeedPost("1")
    val post2 = makeFeedPost("2")
    fakeRepository.timelineResult =
      FeedState.Success(listOf(post1, post2), cursor = null, hasMore = false)
    fakeRepository.deleteResult = Result.success(Unit)

    viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.onDeletePost(post1)
    advanceUntilIdle()

    val slices = viewModel.slices.value
    val allPosts = slices.flatMap { it.items.map { item -> item.post } }
    assertEquals(1, allPosts.size)
    assertEquals("at://test/post/2", allPosts.first().uri)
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
  var likeResult: Result<String> = Result.success("")
  var unlikeResult: Result<Unit> = Result.success(Unit)
  var repostResult: Result<String> = Result.success("")
  var deleteRepostResult: Result<Unit> = Result.success(Unit)
  var deleteResult: Result<Unit> = Result.success(Unit)

  override fun getTimeline(cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }

  override fun getCustomFeed(feedUri: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }

  override fun getAuthorFeed(actor: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
    emit(timelineResult)
  }

  override suspend fun likePost(uri: String, cid: String): Result<String> = likeResult
  override suspend fun unlikePost(likeUri: String): Result<Unit> = unlikeResult
  override suspend fun repost(uri: String, cid: String): Result<String> = repostResult
  override suspend fun deleteRepost(repostUri: String): Result<Unit> = deleteRepostResult
  override suspend fun deletePost(uri: String): Result<Unit> = deleteResult
}
