package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.StarterPack
import blue.catbird.domain.model.StarterPackFeed
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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

@OptIn(ExperimentalCoroutinesApi::class)
class StarterPackWizardStressTest {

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

    private fun sampleFeed(id: Int) = StarterPackFeed(
        uri = "at://did:plc:creator/app.bsky.feed.generator/feed_$id",
        displayName = "Feed $id",
        avatarUrl = "https://example.com/feed_$id.png",
        creatorHandle = "creator$id.bsky.social",
        likeCount = id * 10,
    )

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
    fun `rapid feed addition stress test strictly bounds feeds at 3`() = runTest(testDispatcher) {
        val viewModel = createViewModel()

        // Attempt to add 10 distinct feeds rapidly
        for (i in 1..10) {
            viewModel.addFeed(sampleFeed(i))
        }

        val state = viewModel.state.value
        assertEquals(3, state.feeds.size)
        assertEquals(
            listOf(
                "at://did:plc:creator/app.bsky.feed.generator/feed_1",
                "at://did:plc:creator/app.bsky.feed.generator/feed_2",
                "at://did:plc:creator/app.bsky.feed.generator/feed_3"
            ),
            state.feeds.map { it.uri }
        )
        assertNotNull(state.limitToast)

        // Clear toast and verify
        viewModel.clearLimitToast()
        assertNull(viewModel.state.value.limitToast)
    }

    @Test
    fun `toggleFeed behaves correctly at 3-feed boundary`() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        val f1 = sampleFeed(1)
        val f2 = sampleFeed(2)
        val f3 = sampleFeed(3)
        val f4 = sampleFeed(4)

        viewModel.toggleFeed(f1)
        viewModel.toggleFeed(f2)
        viewModel.toggleFeed(f3)
        assertEquals(3, viewModel.state.value.feeds.size)

        // Toggling an unselected 4th feed should fail to add
        viewModel.toggleFeed(f4)
        assertEquals(3, viewModel.state.value.feeds.size)
        assertFalse(viewModel.state.value.feeds.any { it.uri == f4.uri })

        // Toggling selected feed 2 should remove it
        viewModel.toggleFeed(f2)
        assertEquals(2, viewModel.state.value.feeds.size)
        assertFalse(viewModel.state.value.feeds.any { it.uri == f2.uri })

        // Now toggling feed 4 should succeed
        viewModel.toggleFeed(f4)
        assertEquals(3, viewModel.state.value.feeds.size)
        assertTrue(viewModel.state.value.feeds.any { it.uri == f4.uri })
    }

    @Test
    fun `idempotent feed addition prevents duplicates`() = runTest(testDispatcher) {
        val viewModel = createViewModel()
        val f1 = sampleFeed(1)

        viewModel.addFeed(f1)
        viewModel.addFeed(f1)
        viewModel.addFeed(f1)

        assertEquals(1, viewModel.state.value.feeds.size)
        assertNull(viewModel.state.value.limitToast)
    }

    @Test
    fun `finish creates starter pack with exactly 3 feeds payload`() = runTest(testDispatcher) {
        val feedUrisSlot = slot<List<String>>()
        coEvery {
            starterPackRepository.createStarterPack(
                name = any(),
                description = any(),
                profileDids = any(),
                feedUris = capture(feedUrisSlot),
            )
        } returns Result.success("at://did:plc:me/app.bsky.graph.starterpack/pack1")

        val viewModel = createViewModel()
        viewModel.setName("Awesome Pack")
        viewModel.addProfile(ListMember("did:plc:p1", "p1", "Profile 1", null, ""))

        // Add 3 feeds
        viewModel.addFeed(sampleFeed(1))
        viewModel.addFeed(sampleFeed(2))
        viewModel.addFeed(sampleFeed(3))
        // Try adding 4th
        viewModel.addFeed(sampleFeed(4))

        viewModel.finish()
        advanceUntilIdle()

        coVerify {
            starterPackRepository.createStarterPack(
                name = "Awesome Pack",
                description = null,
                profileDids = listOf("did:plc:p1"),
                feedUris = any(),
            )
        }

        assertEquals(3, feedUrisSlot.captured.size)
        assertEquals(
            listOf(
                "at://did:plc:creator/app.bsky.feed.generator/feed_1",
                "at://did:plc:creator/app.bsky.feed.generator/feed_2",
                "at://did:plc:creator/app.bsky.feed.generator/feed_3"
            ),
            feedUrisSlot.captured
        )
    }

    @Test
    fun `edit mode preserves up to 3 feeds and honors feed cap`() = runTest(testDispatcher) {
        val existingPack = StarterPack(
            uri = "at://did:plc:me/app.bsky.graph.starterpack/edit-1",
            cid = "cid-1",
            name = "Existing Pack",
            description = "Desc",
            descriptionFacets = null,
            creator = ListCreator("did:plc:me", "me.bsky.social", "Me", null),
            listUri = null,
            listItemCount = 1,
            sampleMembers = listOf(ListMember("did:plc:p1", "p1", "P1", null, "")),
            feeds = listOf(sampleFeed(1), sampleFeed(2), sampleFeed(3)),
            joinedAllTimeCount = 0,
            createdAt = "2026-08-24T12:00:00Z",
            indexedAt = "2026-08-24T12:00:00Z",
        )

        coEvery { starterPackRepository.getStarterPack(any()) } returns Result.success(existingPack)

        val handle = SavedStateHandle(mapOf("editRkey" to "edit-1"))
        val viewModel = createViewModel(handle)
        advanceUntilIdle()

        assertEquals(3, viewModel.state.value.feeds.size)

        // Attempt to add 4th feed in edit mode
        viewModel.addFeed(sampleFeed(4))
        assertEquals(3, viewModel.state.value.feeds.size)
        assertNotNull(viewModel.state.value.limitToast)

        // Remove feed 1, then add feed 4
        viewModel.removeFeed(sampleFeed(1).uri)
        assertEquals(2, viewModel.state.value.feeds.size)
        viewModel.addFeed(sampleFeed(4))
        assertEquals(3, viewModel.state.value.feeds.size)
        assertTrue(viewModel.state.value.feeds.any { it.uri == sampleFeed(4).uri })
    }
}
