package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.FeedGenerator
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.SearchResults
import blue.catbird.domain.model.StarterPackFeed
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StarterPackWizardTest {

    private val starterPackRepository = mockk<StarterPackRepository>(relaxed = true)
    private val searchRepository = mockk<SearchRepository>(relaxed = true)
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): WizardViewModel {
        return WizardViewModel(
            starterPackRepository = starterPackRepository,
            searchRepository = searchRepository,
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            savedStateHandle = savedStateHandle,
        )
    }

    private fun mockFeedGenerator(uriStr: String, displayName: String): FeedGenerator {
        return FeedGenerator(
            uri = uriStr,
            cid = "cid-123",
            did = "did:plc:creator1",
            creator = ProfileView(
                did = "did:plc:creator1",
                handle = "creator.bsky.social",
                displayName = "Creator 1",
                avatarUrl = null,
                description = null,
            ),
            displayName = displayName,
            description = "A great feed",
            avatarUrl = null,
            likeCount = 42,
            isOnline = true,
            isValid = true,
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:me",
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gw-1",
            email = null,
            handle = "me.bsky.social",
        )
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(Exception("no profile"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state starts at DETAILS step with empty feeds`() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        val state = viewModel.state.value

        assertEquals(WizardStep.DETAILS, state.step)
        assertEquals("", state.name)
        assertTrue(state.feeds.isEmpty())
        assertTrue(state.suggestedFeeds.isEmpty())
        assertTrue(state.feedSearchResults.isEmpty())
        assertFalse(state.isSearchingFeeds)
    }

    @Test
    fun `feed search query debouncing executes search after 300ms`() = runTest(testDispatcher) {
        val sampleFeeds = listOf(
            mockFeedGenerator("at://did:plc:1/app.bsky.feed.generator/art", "Art Feed"),
            mockFeedGenerator("at://did:plc:1/app.bsky.feed.generator/tech", "Tech Feed"),
        )
        coEvery { searchRepository.searchFeeds("art", any()) } returns Result.success(
            SearchResults(items = sampleFeeds, cursor = null, hasMore = false)
        )

        val viewModel = createViewModel()
        viewModel.updateFeedSearchQuery("art")

        // Before debounce window
        advanceTimeBy(100)
        assertTrue(viewModel.state.value.feedSearchResults.isEmpty())

        // After debounce window
        advanceTimeBy(250)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(2, state.feedSearchResults.size)
        assertEquals("Art Feed", state.feedSearchResults[0].displayName)
        assertEquals("Tech Feed", state.feedSearchResults[1].displayName)
    }

    @Test
    fun `loadSuggestedFeeds populates suggested feeds in state`() = runTest(testDispatcher) {
        val suggested = listOf(
            mockFeedGenerator("at://did:plc:1/app.bsky.feed.generator/news", "News Feed"),
            mockFeedGenerator("at://did:plc:1/app.bsky.feed.generator/science", "Science Feed"),
        )
        coEvery { searchRepository.getSuggestedFeeds() } returns Result.success(suggested)

        val viewModel = createViewModel()
        viewModel.loadSuggestedFeeds()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(2, state.suggestedFeeds.size)
        assertEquals("News Feed", state.suggestedFeeds[0].displayName)
        assertFalse(state.isLoadingSuggestedFeeds)
    }

    @Test
    fun `toggleFeed adds and removes feed correctly`() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        val feed = StarterPackFeed(
            uri = "at://did:plc:1/app.bsky.feed.generator/art",
            displayName = "Art Feed",
            avatarUrl = "https://example.com/avatar.jpg",
            creatorHandle = "artist.bsky.social",
            likeCount = 10,
        )

        // Add feed
        viewModel.toggleFeed(feed)
        assertEquals(1, viewModel.state.value.feeds.size)
        assertEquals("at://did:plc:1/app.bsky.feed.generator/art", viewModel.state.value.feeds[0].uri)

        // Toggle again to remove
        viewModel.toggleFeed(feed)
        assertTrue(viewModel.state.value.feeds.isEmpty())
    }

    @Test
    fun `feed selection strictly enforces maximum cap of 3 feeds`() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        val feed1 = StarterPackFeed("at://feed1", "Feed 1", null, "user1", 1)
        val feed2 = StarterPackFeed("at://feed2", "Feed 2", null, "user2", 2)
        val feed3 = StarterPackFeed("at://feed3", "Feed 3", null, "user3", 3)
        val feed4 = StarterPackFeed("at://feed4", "Feed 4", null, "user4", 4)

        viewModel.addFeed(feed1)
        viewModel.addFeed(feed2)
        viewModel.addFeed(feed3)
        assertEquals(3, viewModel.state.value.feeds.size)

        // Attempting to add 4th feed should be rejected and set limitToast
        viewModel.addFeed(feed4)
        assertEquals(3, viewModel.state.value.feeds.size)
        assertNotNull(viewModel.state.value.limitToast)
        assertTrue(viewModel.state.value.limitToast!!.contains("3 feeds"))
    }
}
