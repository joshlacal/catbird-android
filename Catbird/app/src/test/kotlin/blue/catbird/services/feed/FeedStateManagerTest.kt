package blue.catbird.services.feed

import org.junit.Ignore
import org.junit.Test

/**
 * FeedStateManager and FeedStateStore were moved to _trash/services_old/ in commit 8407ddd (April 2026 M3 Expressive rebuild). The rebuilt feed pipeline is FeedRepository -> feature.home.FeedViewModel with no slice-based state manager.
 *
 * The original test class is preserved verbatim in the comment block at the
 * bottom of this file so it can be revived when the feature is rebuilt.
 * Do not delete; see backlog item N12.
 */
@Ignore("FeedStateManager/FeedStateStore moved to _trash/services_old in Apr 2026 rebuild (8407ddd); feed flow is now FeedRepository -> feature.home.FeedViewModel — 2026-06-09, N12")
class FeedStateManagerTest {
    @Test
    fun placeholderUntilFeatureIsRebuilt() {
        // Intentionally empty: class-level @Ignore keeps this suite skipped.
    }
}

/* ───────────────────── Original pre-rebuild tests (commented) ───────────────────── */
// package blue.catbird.services.feed
// 
// import blue.catbird.domain.model.*
// import blue.catbird.services.moderation.ContentFilterService
// import kotlinx.coroutines.ExperimentalCoroutinesApi
// import kotlinx.coroutines.flow.Flow
// import kotlinx.coroutines.flow.flow
// import kotlinx.coroutines.test.StandardTestDispatcher
// import kotlinx.coroutines.test.TestScope
// import kotlinx.coroutines.test.advanceUntilIdle
// import kotlinx.coroutines.test.runTest
// import org.junit.Assert.*
// import org.junit.Before
// import org.junit.Test
// import blue.catbird.data.repository.FeedRepository
// 
// @OptIn(ExperimentalCoroutinesApi::class)
// class FeedStateManagerTest {
// 
//   private val testDispatcher = StandardTestDispatcher()
//   private val testScope = TestScope(testDispatcher)
//   private lateinit var fakeRepository: FakeFeedRepository
//   private lateinit var shadowManager: PostShadowManager
//   private lateinit var feedTuner: FeedTuner
//   private lateinit var contentFilterService: ContentFilterService
//   private lateinit var manager: FeedStateManager
// 
//   @Before
//   fun setup() {
//     fakeRepository = FakeFeedRepository()
//     shadowManager = PostShadowManager()
//     feedTuner = FeedTuner()
//     contentFilterService = ContentFilterService()
//     manager = FeedStateManager(
//       feedType = FeedType.Timeline,
//       feedRepository = fakeRepository,
//       feedTuner = feedTuner,
//       contentFilterService = contentFilterService,
//       postShadowManager = shadowManager,
//       coroutineScope = testScope,
//     )
//   }
// 
//   @Test
//   fun `initial state is IDLE with empty slices`() = testScope.runTest {
//     assertEquals(FeedStateManager.LoadingState.IDLE, manager.loadingState.value)
//     assertTrue(manager.slices.value.isEmpty())
//   }
// 
//   @Test
//   fun `loadInitialData populates slices from repository`() = testScope.runTest {
//     fakeRepository.timelinePosts = listOf(makePost("at://p/1"), makePost("at://p/2"))
//     manager.loadInitialData()
//     advanceUntilIdle()
//     assertEquals(2, manager.slices.value.size)
//     assertEquals(FeedStateManager.LoadingState.IDLE, manager.loadingState.value)
//   }
// 
//   @Test
//   fun `loadMore appends to existing slices`() = testScope.runTest {
//     fakeRepository.timelinePosts = listOf(makePost("at://p/1"))
//     fakeRepository.timelineCursor = "cursor-1"
//     manager.loadInitialData()
//     advanceUntilIdle()
//     assertEquals(1, manager.slices.value.size)
// 
//     fakeRepository.timelinePosts = listOf(makePost("at://p/2"))
//     fakeRepository.timelineCursor = null
//     manager.loadMore()
//     advanceUntilIdle()
//     assertEquals(2, manager.slices.value.size)
//     assertTrue(manager.hasReachedEnd.value)
//   }
// 
//   @Test
//   fun `refresh resets tuner dedup and reloads`() = testScope.runTest {
//     fakeRepository.timelinePosts = listOf(makePost("at://p/1"))
//     manager.loadInitialData()
//     advanceUntilIdle()
// 
//     fakeRepository.timelinePosts = listOf(makePost("at://p/1"), makePost("at://p/2"))
//     manager.refresh()
//     advanceUntilIdle()
//     assertEquals(2, manager.slices.value.size)
//   }
// 
//   @Test
//   fun `getPostViewModel returns cached instance`() = testScope.runTest {
//     val post = makePost("at://p/1")
//     val vm1 = manager.getPostViewModel(post)
//     val vm2 = manager.getPostViewModel(post)
//     assertSame(vm1, vm2)
//   }
// 
//   @Test
//   fun `loadInitialData sets error state on failure`() = testScope.runTest {
//     fakeRepository.shouldFail = true
//     manager.loadInitialData()
//     advanceUntilIdle()
//     assertEquals(FeedStateManager.LoadingState.ERROR, manager.loadingState.value)
//     assertNotNull(manager.errorMessage.value)
//   }
// 
//   private fun makePost(uri: String) = FeedPost(
//     uri = uri, cid = "cid", author = FeedAuthor("did:alice", "alice", "Alice", null),
//     text = "Hello", indexedAt = "2026-04-01T00:00:00Z", replyCount = 0,
//     repostCount = 0, likeCount = 0, quoteCount = 0, isLiked = false,
//     isReposted = false, isBookmarked = false, likeUri = null, repostUri = null,
//     embed = null, labels = emptyList(), reason = null, reply = null,
//   )
// }
// 
// class FakeFeedRepository : FeedRepository {
//   var timelinePosts: List<FeedPost> = emptyList()
//   var timelineCursor: String? = null
//   var shouldFail: Boolean = false
// 
//   override fun getTimeline(cursor: String?, limit: Int): Flow<FeedState> = flow {
//     if (shouldFail) {
//       emit(FeedState.Error("Test error"))
//     } else {
//       emit(FeedState.Success(timelinePosts, timelineCursor, timelineCursor != null))
//     }
//   }
// 
//   override fun getCustomFeed(feedUri: String, cursor: String?, limit: Int) = getTimeline(cursor, limit)
//   override fun getAuthorFeed(actor: String, cursor: String?, limit: Int) = getTimeline(cursor, limit)
//   override suspend fun likePost(uri: String, cid: String) = Result.success("at://like/1")
//   override suspend fun unlikePost(likeUri: String) = Result.success(Unit)
//   override suspend fun repost(uri: String, cid: String) = Result.success("at://repost/1")
//   override suspend fun deleteRepost(repostUri: String) = Result.success(Unit)
//   override suspend fun deletePost(uri: String) = Result.success(Unit)
// }
