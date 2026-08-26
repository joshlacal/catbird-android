package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.StarterPack
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StarterPackViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val starterPackRepository: StarterPackRepository = mockk(relaxed = true)
    private val listRepository: ListRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val profileShadowManager = ProfileShadowManager()
    private val sessionManager: SessionManager = mockk(relaxed = true)

    private val myDid = "did:plc:me"
    private val packUri = "at://did:plc:creator/app.bsky.graph.starterpack/123"
    private val listUri = "at://did:plc:creator/app.bsky.graph.list/456"

    private fun samplePack(hasFeeds: Boolean) = StarterPack(
        uri = packUri,
        cid = "bafy1",
        name = "My Pack",
        description = "Desc",
        descriptionFacets = null,
        creator = ListCreator("did:plc:creator", "creator.bsky.social", "Creator", null),
        listUri = listUri,
        listItemCount = 3,
        feeds = if (hasFeeds) emptyList() else emptyList(),
        joinedAllTimeCount = 10,
        sampleMembers = emptyList(),
        createdAt = "2026-01-01T00:00:00Z",
        indexedAt = "2026-01-01T00:00:00Z",
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        coEvery { listRepository.getList(any(), any()) } returns Result.success(
            blue.catbird.domain.model.ListWithMembers(mockk(relaxed = true), emptyList(), null, false)
        )
        every { sessionManager.getSession() } returns SessionData(
            did = myDid,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gateway",
            email = "me@example.com",
            handle = "me.bsky.social"
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `starter pack without feeds does not include FEEDS tab`() = runTest {
        coEvery { starterPackRepository.getStarterPack(packUri) } returns Result.success(
            samplePack(hasFeeds = false)
        )

        val vm = StarterPackViewModel(
            starterPackRepository = starterPackRepository,
            listRepository = listRepository,
            profileRepository = profileRepository,
            profileShadowManager = profileShadowManager,
            sessionManager = sessionManager,
            savedStateHandle = SavedStateHandle(mapOf("uri" to packUri))
        )
        advanceUntilIdle()

        val state = vm.uiState.value as StarterPackUiState.Success
        assertFalse(state.tabs.contains(StarterPackTab.FEEDS))
    }

    @Test
    fun `followAll follows non-followed members and updates profile shadow`() = runTest {
        val member1 = ListMember("did:plc:user1", "user1", null, null, "", isFollowing = false)
        val member2 = ListMember("did:plc:user2", "user2", null, null, "", isFollowing = true) // already followed

        coEvery { starterPackRepository.getStarterPack(packUri) } returns Result.success(
            samplePack(hasFeeds = false)
        )
        coEvery { starterPackRepository.getAllListMembers(listUri) } returns Result.success(
            listOf(member1, member2)
        )
        coEvery { starterPackRepository.followAll(listOf("did:plc:user1"), packUri, "bafy1") } returns Result.success(
            mapOf("did:plc:user1" to "at://$myDid/app.bsky.graph.follow/f1")
        )

        val vm = StarterPackViewModel(
            starterPackRepository = starterPackRepository,
            listRepository = listRepository,
            profileRepository = profileRepository,
            profileShadowManager = profileShadowManager,
            sessionManager = sessionManager,
            savedStateHandle = SavedStateHandle(mapOf("uri" to packUri))
        )
        advanceUntilIdle()

        vm.followAll()
        advanceUntilIdle()

        val shadow = profileShadowManager.shadow("did:plc:user1")
        assertEquals(ShadowUri.Set("at://$myDid/app.bsky.graph.follow/f1"), shadow?.followingUri)
    }
}
