package blue.catbird.feature.search.tag

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.SearchRepository
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.PostSearchPage
import blue.catbird.domain.search.SearchFilters
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TagFeedViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val searchRepository: SearchRepository = mockk(relaxed = true)
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val postShadowManager: PostShadowManager = mockk(relaxed = true)

    private fun makePost(uri: String): FeedPost {
        return FeedPost(
            uri = uri,
            cid = "cid",
            author = FeedAuthor("did:plc:a", "alice", "Alice", null),
            text = "Post text",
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
        every { postShadowManager.revision } returns MutableStateFlow(0L)
        every { postShadowManager.mergeInto(any()) } answers { firstArg() }
        coEvery { searchRepository.searchPosts(any(), any(), any(), any()) } returns Result.success(
            PostSearchPage(posts = listOf(makePost("at://post/1")), cursor = "cur1", hasMore = true, detectedQueryLanguages = emptyList())
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `hashtag title formats lowercased with hash`() = runTest {
        val handle = SavedStateHandle(mapOf("tag" to "KotlinAndroid"))
        val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, handle)
        advanceUntilIdle()

        assertEquals("#kotlinandroid", vm.uiState.value.title)
        assertNull(vm.uiState.value.subtitle)
        assertTrue(vm.buildShareUrl().contains("hashtag/KotlinAndroid"))
    }

    @Test
    fun `cashtag title formats uppercased with dollar sign`() = runTest {
        val handle = SavedStateHandle(mapOf("tag" to "\$aapl"))
        val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, handle)
        advanceUntilIdle()

        assertEquals("\$AAPL", vm.uiState.value.title)
    }

    @Test
    fun `author subtitle appears when author param present`() = runTest {
        val handle = SavedStateHandle(mapOf("tag" to "cats", "author" to "alice.bsky.social"))
        val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, handle)
        advanceUntilIdle()

        assertEquals("#cats", vm.uiState.value.title)
        assertEquals("From @alice.bsky.social", vm.uiState.value.subtitle)
        assertTrue(vm.buildShareUrl().contains("author=alice.bsky.social"))
    }

    @Test
    fun `topic mode sets topic title and query`() = runTest {
        val handle = SavedStateHandle(mapOf("topic" to "Machine%20Learning"))
        val vm = TagFeedViewModel(searchRepository, postInteractionService, postShadowManager, handle)
        advanceUntilIdle()

        assertEquals("Machine Learning", vm.uiState.value.title)
        assertTrue(vm.buildShareUrl().contains("topic/"))
    }
}
