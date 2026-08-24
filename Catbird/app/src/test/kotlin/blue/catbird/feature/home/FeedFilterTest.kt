package blue.catbird.feature.home

import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.repository.BookmarkRepository
import blue.catbird.data.repository.FeedRepository
import blue.catbird.data.repository.PostInteractionRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.FeedReplyRef
import blue.catbird.domain.model.FeedState
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.SavedFeed
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.AppBskyFeedDefsGeneratorView
import blue.catbird.services.interactions.PostInteractionService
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests for the QA-10 post-fetch feed filter in
 * [blue.catbird.feature.home.FeedViewModel] — hide replies / reposts / quote
 * posts, backed by [SettingsRepository]. Mirrors iOS `FeedFilterSettings`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FeedFilterTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var fakeRepository: FakeFilterFeedRepository
  private lateinit var profileRepository: ProfileRepository
  private lateinit var atProtoClient: ATProtoClient
  private lateinit var postInteractionService: PostInteractionService

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    fakeRepository = FakeFilterFeedRepository()
    profileRepository = mockk(relaxed = true)
    atProtoClient = mockk { every { getDid() } returns null }
    postInteractionService = mockk(relaxed = true)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(
    hideReplies: Boolean = false,
    hideReposts: Boolean = false,
    hideQuotePosts: Boolean = false,
  ): FeedViewModel {
    val prefs = PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(
      feedViewPrefs = blue.catbird.data.prefs.model.FeedViewPrefs(
        hideReplies = hideReplies,
        hideReposts = hideReposts,
        hideQuotePosts = hideQuotePosts
      )
    )
    val preferencesRepository: PreferencesRepository = mockk(relaxed = true) {
      every { preferences } returns kotlinx.coroutines.flow.MutableStateFlow(prefs)
    }
    val postInteractionRepository: PostInteractionRepository = mockk(relaxed = true)
    val postShadowManager = PostShadowManager()
    val bookmarkRepository: BookmarkRepository = mockk(relaxed = true)
    return FeedViewModel(
      fakeRepository, profileRepository, atProtoClient, postInteractionRepository, postInteractionService, postShadowManager, preferencesRepository, bookmarkRepository,
    )
  }

  @Test
  fun `no filters shows all posts`() = runTest {
    val vm = createViewModel()
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertEquals(4, uris.size)
    assertTrue(uris.containsAll(listOf(URI_NORMAL, URI_REPLY, URI_REPOST, URI_QUOTE)))
  }

  @Test
  fun `hide replies removes reply posts only`() = runTest {
    val vm = createViewModel(hideReplies = true)
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertFalse("reply should be hidden", uris.contains(URI_REPLY))
    assertTrue(uris.containsAll(listOf(URI_NORMAL, URI_REPOST, URI_QUOTE)))
  }

  @Test
  fun `hide reposts removes repost posts only`() = runTest {
    val vm = createViewModel(hideReposts = true)
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertFalse("repost should be hidden", uris.contains(URI_REPOST))
    assertTrue(uris.containsAll(listOf(URI_NORMAL, URI_REPLY, URI_QUOTE)))
  }

  @Test
  fun `hide quote posts removes quote posts only`() = runTest {
    val vm = createViewModel(hideQuotePosts = true)
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertFalse("quote should be hidden", uris.contains(URI_QUOTE))
    assertTrue(uris.containsAll(listOf(URI_NORMAL, URI_REPLY, URI_REPOST)))
  }

  @Test
  fun `hide replies does not hide a reposted reply`() = runTest {
    // A repost whose underlying post is also a reply: only the repost toggle
    // should govern it, not the reply toggle.
    fakeRepository.posts = listOf(
      makePost(URI_NORMAL),
      makePost(
        URI_REPOST,
        reason = FeedReason.Repost(authorB(), "2024-01-01T00:00:00.000Z"),
        reply = replyRef(),
      ),
    )

    val vm = createViewModel(hideReplies = true)
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertTrue("reposted reply must survive the reply filter", uris.contains(URI_REPOST))
    assertEquals(2, uris.size)
  }

  @Test
  fun `all filters on hides replies reposts and quotes together`() = runTest {
    val vm = createViewModel(hideReplies = true, hideReposts = true, hideQuotePosts = true)
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertEquals(listOf(URI_NORMAL), uris)
  }

  @Test
  fun `no filter folds a parent into its reply slice`() = runTest {
    // P is a standalone top-level post; R is a reply to P on the same page,
    // carrying P as PARENT_REPLY context. Dedupe must fold P into R's slice.
    fakeRepository.posts = listOf(makePost(URI_NORMAL), foldedReplyToNormal())

    val vm = createViewModel()
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertEquals("P is folded into R's slice, not a separate row", listOf(URI_REPLY), uris)
  }

  @Test
  fun `hide replies re-expands a parent that was folded into a filtered reply`() = runTest {
    // Regression: with hide-replies on, R is filtered out — but P (a legitimate
    // top-level, non-reply post) must NOT vanish just because it had been folded
    // into R's slice. Filtering runs before dedupe so P re-expands.
    fakeRepository.posts = listOf(makePost(URI_NORMAL), foldedReplyToNormal())

    val vm = createViewModel(hideReplies = true)
    advanceUntilIdle()

    val uris = vm.uiState.value.posts.map { it.uri }
    assertFalse("reply is hidden", uris.contains(URI_REPLY))
    assertEquals("parent P survives on its own", listOf(URI_NORMAL), uris)
  }

  // ── Helpers ──────────────────────────────────────────────────────────

  private fun authorA() = FeedAuthor("did:plc:a", "a.bsky.social", "Alice", null)
  private fun authorB() = FeedAuthor("did:plc:b", "b.bsky.social", "Bob", null)

  private fun replyRef() = FeedReplyRef(
    parentAuthor = authorB(),
    rootAuthor = authorB(),
    parentUri = "at://test/post/parent",
    rootUri = "at://test/post/root",
  )

  private fun makePost(
    uri: String,
    reason: FeedReason? = null,
    reply: FeedReplyRef? = null,
    embed: FeedEmbed? = null,
  ) = FeedPost(
    uri = uri,
    cid = "cid-$uri",
    author = authorA(),
    text = "text for $uri",
    indexedAt = "2024-01-01T00:00:00.000Z",
    replyCount = 0,
    repostCount = 0,
    likeCount = 0,
    quoteCount = 0,
    isLiked = false,
    isReposted = false,
    isBookmarked = false,
    likeUri = null,
    repostUri = null,
    embed = embed,
    labels = emptyList(),
    reason = reason,
    reply = reply,
  )

  /** A reply to URI_NORMAL that folds URI_NORMAL in as PARENT_REPLY context. */
  private fun foldedReplyToNormal() = makePost(URI_REPLY, reply = replyRef()).copy(
    sliceKind = blue.catbird.domain.model.ThreadSliceKind.PARENT_REPLY,
    parentPost = blue.catbird.domain.model.ThreadContextPost(
      uri = URI_NORMAL,
      cid = "cid-$URI_NORMAL",
      author = authorA(),
      text = "text for $URI_NORMAL",
      indexedAt = "2024-01-01T00:00:00.000Z",
    ),
  )

  private fun quoteEmbed() = FeedEmbed.Record(
    QuotePost(
      uri = "at://test/post/quoted",
      cid = "cid-quoted",
      author = authorB(),
      text = "quoted text",
      indexedAt = "2024-01-01T00:00:00.000Z",
      embed = null,
    ),
  )

  companion object {
    private const val URI_NORMAL = "at://test/post/normal"
    private const val URI_REPLY = "at://test/post/reply"
    private const val URI_REPOST = "at://test/post/repost"
    private const val URI_QUOTE = "at://test/post/quote"
  }

  /** Default mixed feed used by the single-filter tests. */
  private inner class FakeFilterFeedRepository : FeedRepository {
    var posts: List<FeedPost> = listOf(
      makePost(URI_NORMAL),
      makePost(URI_REPLY, reply = replyRef()),
      makePost(URI_REPOST, reason = FeedReason.Repost(authorB(), "2024-01-01T00:00:00.000Z")),
      makePost(URI_QUOTE, embed = quoteEmbed()),
    )

    private fun success(): Flow<FeedState> = flow {
      emit(FeedState.Success(posts, cursor = null, hasMore = false))
    }

    override fun getFeed(descriptor: FeedDescriptor, cursor: String?, limit: Int): Flow<FeedState> = success()
    override suspend fun peekLatest(descriptor: FeedDescriptor): FeedPost? = posts.firstOrNull()
    override fun getTimeline(cursor: String?, limit: Int): Flow<FeedState> = success()
    override fun getCustomFeed(feedUri: String, cursor: String?, limit: Int): Flow<FeedState> = success()
    override fun getAuthorFeed(actor: String, cursor: String?, limit: Int): Flow<FeedState> = success()
    override fun observeSavedFeeds(): Flow<List<SavedFeed>> = flowOf(emptyList())
    override suspend fun getSavedFeeds(): Result<List<SavedFeed>> = Result.success(emptyList())
    override suspend fun likePost(uri: String, cid: String): Result<String> = Result.success("")
    override suspend fun unlikePost(likeUri: String): Result<Unit> = Result.success(Unit)
    override suspend fun repost(uri: String, cid: String): Result<String> = Result.success("")
    override suspend fun deleteRepost(repostUri: String): Result<Unit> = Result.success(Unit)
    override suspend fun deletePost(uri: String): Result<Unit> = Result.success(Unit)

    override suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView> =
      Result.failure(Exception("Not implemented"))

    override suspend fun getPopularFeedGenerators(
      limit: Int,
      cursor: String?,
    ): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>> =
      Result.success(emptyList<AppBskyFeedDefsGeneratorView>() to null)
  }
}
