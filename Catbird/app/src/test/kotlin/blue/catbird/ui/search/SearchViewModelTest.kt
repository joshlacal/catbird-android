package blue.catbird.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.TypeaheadProfile
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.SearchResults
import blue.catbird.feature.search.SearchTab
import blue.catbird.feature.search.SearchUiState
import blue.catbird.feature.search.TrendingTopic
import org.junit.Ignore

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeRepository: FakeSearchRepository
    // We can't directly instantiate SearchViewModel in unit tests because
    // it requires an Android Context for SharedPreferences. Instead we test
    // the repository and state logic indirectly.

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeSearchRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── Repository tests ────────────────────────────────────────────────

    @Test
    fun `searchActorsTypeahead returns mapped profiles`() = runTest {
        val result = fakeRepository.searchActorsTypeahead("ali")
        assertTrue(result.isSuccess)
        val profiles = result.getOrThrow()
        assertEquals(1, profiles.size)
        assertEquals("did:plc:alice", profiles[0].did)
        assertEquals("alice.bsky.social", profiles[0].handle)
    }

    @Test
    fun `searchActorsTypeahead empty query returns empty list`() = runTest {
        val result = fakeRepository.searchActorsTypeahead("")
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun `searchActors returns paginated results`() = runTest {
        val result = fakeRepository.searchActors("alice")
        assertTrue(result.isSuccess)
        val searchResults = result.getOrThrow()
        assertEquals(1, searchResults.items.size)
        assertEquals("cursor-2", searchResults.cursor)
        assertTrue(searchResults.hasMore)
    }

    @Test
    fun `searchPosts returns paginated results`() = runTest {
        val result = fakeRepository.searchPosts("hello")
        assertTrue(result.isSuccess)
        val searchResults = result.getOrThrow()
        assertEquals(1, searchResults.items.size)
        assertEquals("hello world", searchResults.items[0].text)
    }

    @Test
    fun `searchPosts with sort parameter works`() = runTest {
        val result = fakeRepository.searchPosts("hello", sort = "latest")
        assertTrue(result.isSuccess)
    }

    @Test
    fun `getSuggestions returns profiles`() = runTest {
        val result = fakeRepository.getSuggestions()
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().size)
    }

    @Test
    fun `getSuggestedFeeds returns feeds`() = runTest {
        val result = fakeRepository.getSuggestedFeeds()
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().items.size)
        assertEquals("What's Hot", result.getOrThrow().items[0].displayName)
    }

    @Test
    fun `searchActors with cursor paginates`() = runTest {
        val page1 = fakeRepository.searchActors("alice")
        assertTrue(page1.isSuccess)
        val cursor = page1.getOrThrow().cursor

        val page2 = fakeRepository.searchActors("alice", cursor = cursor)
        assertTrue(page2.isSuccess)
        // Second page has no cursor (end of results)
        assertFalse(page2.getOrThrow().hasMore)
    }

    @Test
    fun `repository failure returns Result failure`() = runTest {
        fakeRepository.shouldFail = true
        val result = fakeRepository.searchPosts("test")
        assertTrue(result.isFailure)
    }

    // ── SearchUiState tests ─────────────────────────────────────────────
    // (Rebuilt SearchUiState in feature.search defaults to the TOP tab and
    // replaced isSearchActive/typeaheadResults/hasSearched with
    // isSearching/posts/people/feeds.)

    @Test
    fun `initial SearchUiState has correct defaults`() {
        val state = SearchUiState()
        assertEquals("", state.query)
        assertFalse(state.isSearching)
        assertEquals(SearchTab.TOP, state.selectedTab)
        assertTrue(state.posts.isEmpty())
        assertTrue(state.people.isEmpty())
        assertTrue(state.feeds.isEmpty())
        assertFalse(state.hasMore)
    }

    @Test
    fun `SearchTab has correct entries`() {
        assertEquals(4, SearchTab.entries.size)
        assertEquals(SearchTab.TOP, SearchTab.entries[0])
        assertEquals(SearchTab.POSTS, SearchTab.entries[1])
        assertEquals(SearchTab.PEOPLE, SearchTab.entries[2])
        assertEquals(SearchTab.FEEDS, SearchTab.entries[3])
    }

    // ── HashtagUiState tests ────────────────────────────────────────────

    @Ignore("HashtagUiState moved to _trash/ui_old in Apr 2026 M3 Expressive rebuild; rebuilt search has no hashtag screen state — 2026-06-09, N12")
    @Test
    fun `HashtagUiState defaults are correct`() {
        // Original assertions (pre-rebuild state class):
        // val state = HashtagUiState()
        // assertEquals("", state.tag)
        // assertTrue(state.posts.isEmpty())
        // assertFalse(state.isLoading)
        // assertFalse(state.isRefreshing)
    }
}

// ── Fake repository for testing ─────────────────────────────────────────

class FakeSearchRepository : SearchRepository {

    var shouldFail = false

    private val fakeProfile = ProfileView(
        did = "did:plc:alice",
        handle = "alice.bsky.social",
        displayName = "Alice",
        avatarUrl = null,
        description = "Hello",
        isFollowing = false,
        followUri = null,
        isFollowedBy = false,
    )

    private val fakePost = FeedPost(
        uri = "at://did:plc:alice/app.bsky.feed.post/abc",
        cid = "bafyrei...",
        author = FeedAuthor(
            did = "did:plc:alice",
            handle = "alice.bsky.social",
            displayName = "Alice",
            avatarUrl = null,
        ),
        text = "hello world",
        indexedAt = "2024-01-01T00:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = 5,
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

    private val fakeFeed = FeedGenerator(
        uri = "at://did:plc:xxx/app.bsky.feed.generator/whats-hot",
        cid = "bafyrei...",
        did = "did:plc:xxx",
        creator = fakeProfile,
        displayName = "What's Hot",
        description = "Popular posts",
        avatarUrl = null,
        likeCount = 1000,
        isOnline = true,
        isValid = true,
    )

    override suspend fun searchActorsTypeahead(
        query: String,
        limit: Int,
    ): Result<List<TypeaheadProfile>> {
        if (shouldFail) return Result.failure(Exception("Network error"))
        if (query.isBlank()) return Result.success(emptyList())
        return Result.success(
            listOf(
                TypeaheadProfile(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                )
            )
        )
    }

    override suspend fun searchActors(
        query: String,
        cursor: String?,
    ): Result<SearchResults<ProfileView>> {
        if (shouldFail) return Result.failure(Exception("Network error"))
        return if (cursor == null) {
            Result.success(SearchResults(listOf(fakeProfile), "cursor-2", true))
        } else {
            Result.success(SearchResults(listOf(fakeProfile), null, false))
        }
    }

    override suspend fun searchPosts(
        query: String,
        cursor: String?,
        sort: String?,
    ): Result<SearchResults<FeedPost>> {
        if (shouldFail) return Result.failure(Exception("Network error"))
        return Result.success(SearchResults(listOf(fakePost), "cursor-p2", true))
    }

    override suspend fun getSuggestions(
        cursor: String?,
    ): Result<List<ProfileView>> {
        if (shouldFail) return Result.failure(Exception("Network error"))
        return Result.success(listOf(fakeProfile, fakeProfile.copy(did = "did:plc:bob", handle = "bob.bsky.social")))
    }

    override suspend fun getSuggestedFeeds(
        cursor: String?,
    ): Result<SearchResults<FeedGenerator>> {
        if (shouldFail) return Result.failure(Exception("Network error"))
        return Result.success(SearchResults(listOf(fakeFeed), null, false))
    }

    override suspend fun getTrendingTopics(limit: Int): Result<List<TrendingTopic>> {
        if (shouldFail) return Result.failure(Exception("Network error"))
        return Result.success(emptyList())
    }
}
