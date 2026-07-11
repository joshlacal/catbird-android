package blue.catbird.feature.feeds

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.FeedRepository
import blue.catbird.domain.model.*
import blue.catbird.petrel.core.types.*
import blue.catbird.petrel.generated.*
import blue.catbird.services.interactions.PostInteractionService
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeRepository: FakeFeedRepository
    private lateinit var postInteractionService: PostInteractionService
    private lateinit var viewModel: FeedDetailViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeFeedRepository()
        postInteractionService = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(feedUri: String = "at://did:plc:123/app.bsky.feed.generator/test"): FeedDetailViewModel {
        val savedStateHandle = SavedStateHandle(mapOf("feedUri" to feedUri))
        return FeedDetailViewModel(savedStateHandle, fakeRepository, postInteractionService)
            .also { viewModel = it }
    }

    @Test
    fun `initial load populates posts`() = runTest {
        val feedUri = "at://did:plc:123/app.bsky.feed.generator/test"
        val generator = makeGeneratorView(feedUri, "Test Feed")
        val posts = listOf(makeFeedPost("1"), makeFeedPost("2"))

        fakeRepository.generatorResult = Result.success(generator)
        fakeRepository.customFeedResult = FeedState.Success(posts, cursor = "c1", hasMore = true)

        viewModel = createViewModel(feedUri)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.error)
        assertEquals(generator, state.generator)
        assertEquals(2, state.posts.size)
        assertEquals("c1", state.cursor)
    }

    @Test
    fun `loadMore appends with cursor`() = runTest {
        val feedUri = "at://did:plc:123/app.bsky.feed.generator/test"
        val generator = makeGeneratorView(feedUri, "Test Feed")
        val posts1 = listOf(makeFeedPost("1"))
        val posts2 = listOf(makeFeedPost("2"))

        fakeRepository.generatorResult = Result.success(generator)
        fakeRepository.customFeedResult = FeedState.Success(posts1, cursor = "c1", hasMore = true)

        viewModel = createViewModel(feedUri)
        advanceUntilIdle()

        fakeRepository.customFeedResult = FeedState.Success(posts2, cursor = "c2", hasMore = true)
        viewModel.loadMore()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoadingMore)
        assertEquals(2, state.posts.size)
        assertEquals("c2", state.cursor)
    }

    @Test
    fun `error sets uiState error`() = runTest {
        val feedUri = "at://did:plc:123/app.bsky.feed.generator/test"
        fakeRepository.customFeedResult = FeedState.Error("Failed to fetch posts")

        viewModel = createViewModel(feedUri)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals("Failed to fetch posts", state.error)
    }

    private fun makeGeneratorView(uri: String, displayName: String) = AppBskyFeedDefsGeneratorView(
        uri = ATProtocolURI(uri),
        cid = CID("cid-gen"),
        did = DID.parse("did:plc:generator"),
        creator = AppBskyActorDefsProfileView(
            did = DID.parse("did:plc:creator"),
            handle = Handle("creator.handle")
        ),
        displayName = displayName,
        likeCount = 42,
        indexedAt = ATProtocolDate("2024-01-01T00:00:00.000Z")
    )

    private fun makeFeedPost(id: String) = FeedPost(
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

    private class FakeFeedRepository : FeedRepository {
        var timelineResult: FeedState = FeedState.Loading
        var customFeedResult: FeedState = FeedState.Loading
        var generatorResult: Result<AppBskyFeedDefsGeneratorView> = Result.failure(Exception("Not implemented"))

        override fun getTimeline(cursor: String?, limit: Int): Flow<FeedState> = flow {
            emit(timelineResult)
        }

        override fun getCustomFeed(feedUri: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
            emit(customFeedResult)
        }

        override fun getAuthorFeed(actor: String, cursor: String?, limit: Int): Flow<FeedState> = flow {
            emit(timelineResult)
        }

        override suspend fun getSavedFeeds(): Result<List<SavedFeed>> = Result.success(emptyList())
        override suspend fun likePost(uri: String, cid: String): Result<String> = Result.success("")
        override suspend fun unlikePost(likeUri: String): Result<Unit> = Result.success(Unit)
        override suspend fun repost(uri: String, cid: String): Result<String> = Result.success("")
        override suspend fun deleteRepost(repostUri: String): Result<Unit> = Result.success(Unit)
        override suspend fun deletePost(uri: String): Result<Unit> = Result.success(Unit)

        override suspend fun getFeedGenerator(feedUri: String): Result<AppBskyFeedDefsGeneratorView> = generatorResult
        override suspend fun getPopularFeedGenerators(limit: Int, cursor: String?): Result<Pair<List<AppBskyFeedDefsGeneratorView>, String?>> =
            Result.success(emptyList<AppBskyFeedDefsGeneratorView>() to null)
    }
}
