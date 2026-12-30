package blue.catbird.feature.starterpacks

import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ListRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.StarterPackRepository
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.StarterPack
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    private val postInteractionService: PostInteractionService = mockk(relaxed = true)
    private val postShadowManager = PostShadowManager()

    private val myDid = "did:plc:me"
    private val packUri = "at://did:plc:creator/app.bsky.graph.starterpack/123"
    private val listUri = "at://did:plc:creator/app.bsky.graph.list/456"

    private fun samplePack(hasFeeds: Boolean) =
        StarterPack(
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
        coEvery { listRepository.getList(any(), any()) } returns
            Result.success(
                blue.catbird.domain.model
                    .ListWithMembers(mockk(relaxed = true), emptyList(), null, false),
            )
        every { sessionManager.getSession() } returns
            SessionData(
                did = myDid,
                accessToken = "access",
                refreshToken = "refresh",
                gatewaySessionId = "gateway",
                email = "me@example.com",
                handle = "me.bsky.social",
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `starter pack without feeds does not include FEEDS tab`() =
        runTest {
            coEvery { starterPackRepository.getStarterPack(packUri) } returns
                Result.success(
                    samplePack(hasFeeds = false),
                )

            val vm =
                StarterPackViewModel(
                    starterPackRepository = starterPackRepository,
                    listRepository = listRepository,
                    profileRepository = profileRepository,
                    profileShadowManager = profileShadowManager,
                    sessionManager = sessionManager,
                    postInteractionService = postInteractionService,
                    postShadowManager = postShadowManager,
                    savedStateHandle = SavedStateHandle(mapOf("uri" to packUri)),
                )
            advanceUntilIdle()

            val state = vm.uiState.value as StarterPackUiState.Success
            assertFalse(state.tabs.contains(StarterPackTab.FEEDS))
        }

    @Test
    fun `followAll follows non-followed members and updates profile shadow`() =
        runTest {
            val member1 = ListMember("did:plc:user1", "user1", null, null, "", isFollowing = false)
            val member2 = ListMember("did:plc:user2", "user2", null, null, "", isFollowing = true) // already followed

            coEvery { starterPackRepository.getStarterPack(packUri) } returns
                Result.success(
                    samplePack(hasFeeds = false),
                )
            coEvery { starterPackRepository.getAllListMembers(listUri) } returns
                Result.success(
                    listOf(member1, member2),
                )
            coEvery { starterPackRepository.followAll(listOf("did:plc:user1"), packUri, "bafy1") } returns
                Result.success(
                    mapOf("did:plc:user1" to "at://$myDid/app.bsky.graph.follow/f1"),
                )

            val vm =
                StarterPackViewModel(
                    starterPackRepository = starterPackRepository,
                    listRepository = listRepository,
                    profileRepository = profileRepository,
                    profileShadowManager = profileShadowManager,
                    sessionManager = sessionManager,
                    postInteractionService = postInteractionService,
                    postShadowManager = postShadowManager,
                    savedStateHandle = SavedStateHandle(mapOf("uri" to packUri)),
                )
            advanceUntilIdle()

            vm.followAll()
            advanceUntilIdle()

            val shadow = profileShadowManager.shadow("did:plc:user1")
            assertEquals(ShadowUri.Set("at://$myDid/app.bsky.graph.follow/f1"), shadow?.followingUri)
        }

    private val followUri = "at://did:plc:me/app.bsky.graph.follow/f9"
    private val stranger = ListMember("did:plc:s", "stranger", null, null, "item1", isFollowing = false)
    private val friend = ListMember("did:plc:f", "friend", null, null, "item2", isFollowing = true, followingUri = followUri)
    private val self = ListMember("did:plc:me", "me", null, null, "item3", isFollowing = false)

    private fun TestScope.loadedViewModel(members: List<ListMember> = listOf(stranger, friend, self)): StarterPackViewModel {
        coEvery { starterPackRepository.getStarterPack(packUri) } returns Result.success(samplePack(hasFeeds = false))
        coEvery { listRepository.getList(any(), any()) } returns
            Result.success(
                blue.catbird.domain.model
                    .ListWithMembers(mockk(relaxed = true), members, null, false),
            )
        val vm =
            StarterPackViewModel(
                starterPackRepository = starterPackRepository,
                listRepository = listRepository,
                profileRepository = profileRepository,
                profileShadowManager = profileShadowManager,
                sessionManager = sessionManager,
                postInteractionService = postInteractionService,
                postShadowManager = postShadowManager,
                savedStateHandle = SavedStateHandle(mapOf("uri" to packUri)),
            )
        advanceUntilIdle()
        return vm
    }

    private fun StarterPackViewModel.member(did: String) = (uiState.value as StarterPackUiState.Success).members.first { it.did == did }

    private fun TestScope.collectEvents(vm: StarterPackViewModel): MutableList<StarterPackEvent> {
        val events = mutableListOf<StarterPackEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.toList(events) }
        return events
    }

    private val post: FeedPost = mockk(relaxed = true)

    @Test
    fun `post actions delegate to PostInteractionService`() =
        runTest {
            val vm = loadedViewModel()
            vm.toggleLike(post)
            vm.toggleRepost(post)
            vm.toggleBookmark(post)
            advanceUntilIdle()

            coVerify(exactly = 1) { postInteractionService.toggleLike(post, any()) }
            coVerify(exactly = 1) { postInteractionService.toggleRepost(post, any()) }
            coVerify(exactly = 1) { postInteractionService.toggleBookmark(post) }
        }

    @Test
    fun `failed post action surfaces a toast`() =
        runTest {
            coEvery { postInteractionService.toggleLike(any(), any()) } returns Result.failure(IllegalStateException("x"))
            val vm = loadedViewModel()
            val events = collectEvents(vm)

            vm.toggleLike(post)
            advanceUntilIdle()

            assertEquals(listOf(StarterPackEvent.Toast("Couldn't update like")), events)
        }

    @Test
    fun `toggleFollowMember follows a member and records the follow uri`() =
        runTest {
            coEvery { profileRepository.followUser("did:plc:s") } returns Result.success(followUri)
            val vm = loadedViewModel()

            vm.toggleFollowMember(stranger)
            advanceUntilIdle()

            assertTrue(vm.member("did:plc:s").isFollowing)
            assertEquals(followUri, vm.member("did:plc:s").followingUri)
            assertEquals(ShadowUri.Set(followUri), profileShadowManager.shadow("did:plc:s")?.followingUri)
            assertFalse("did:plc:s" in (vm.uiState.value as StarterPackUiState.Success).pendingFollowDids)
        }

    @Test
    fun `toggleFollowMember unfollows using the existing follow uri`() =
        runTest {
            coEvery { profileRepository.unfollowUser(followUri) } returns Result.success(Unit)
            val vm = loadedViewModel()

            vm.toggleFollowMember(friend)
            advanceUntilIdle()

            coVerify(exactly = 1) { profileRepository.unfollowUser(followUri) }
            assertFalse(vm.member("did:plc:f").isFollowing)
            assertNull(vm.member("did:plc:f").followingUri)
            assertEquals(ShadowUri.Cleared, profileShadowManager.shadow("did:plc:f")?.followingUri)
        }

    @Test
    fun `toggleFollowMember failure rolls back and shows a toast`() =
        runTest {
            coEvery { profileRepository.followUser("did:plc:s") } returns Result.failure(IllegalStateException("x"))
            val vm = loadedViewModel()
            val events = collectEvents(vm)

            vm.toggleFollowMember(stranger)
            advanceUntilIdle()

            assertFalse(vm.member("did:plc:s").isFollowing)
            assertNull(profileShadowManager.shadow("did:plc:s")?.followingUri)
            assertEquals(listOf(StarterPackEvent.Toast("Couldn't follow @stranger")), events)
        }

    @Test
    fun `toggleFollowMember ignores the viewer and repeat taps while pending`() =
        runTest {
            coEvery { profileRepository.followUser(any()) } returns Result.success(followUri)
            val vm = loadedViewModel()

            vm.toggleFollowMember(self)
            vm.toggleFollowMember(stranger)
            vm.toggleFollowMember(stranger)
            advanceUntilIdle()

            coVerify(exactly = 0) { profileRepository.followUser("did:plc:me") }
            coVerify(exactly = 1) { profileRepository.followUser("did:plc:s") }
        }

    @Test
    fun `createListFromMembers calls addMembersBatch once and never calls addMember`() =
        runTest {
            val newListUri = "at://$myDid/app.bsky.graph.list/cloned1"
            val members =
                (1..150).map { idx ->
                    ListMember("did:plc:m$idx", "m$idx.bsky.social", null, null, "item$idx", isFollowing = false)
                }
            coEvery { starterPackRepository.getAllListMembers(listUri) } returns Result.success(members)
            coEvery {
                listRepository.createList(
                    name = "My Pack",
                    purpose = ListPurpose.CURATE_LIST,
                    description = "Desc",
                )
            } returns Result.success(newListUri)
            coEvery {
                listRepository.addMembersBatch(newListUri, members.map { it.did })
            } returns Result.success(Unit)

            val vm = loadedViewModel()
            val events = collectEvents(vm)

            vm.createListFromMembers()
            advanceUntilIdle()

            coVerify(exactly = 1) { listRepository.addMembersBatch(newListUri, members.map { it.did }) }
            coVerify(exactly = 0) { listRepository.addMember(any(), any()) }
            assertEquals(listOf(StarterPackEvent.CreatedList(newListUri)), events)
        }

    @Test
    fun `createListFromMembers emits toast before CreatedList on batch failure`() =
        runTest {
            val newListUri = "at://$myDid/app.bsky.graph.list/cloned2"
            val members = listOf(stranger, friend)
            coEvery { starterPackRepository.getAllListMembers(listUri) } returns Result.success(members)
            coEvery {
                listRepository.createList(
                    name = "My Pack",
                    purpose = ListPurpose.CURATE_LIST,
                    description = "Desc",
                )
            } returns Result.success(newListUri)
            coEvery {
                listRepository.addMembersBatch(newListUri, listOf(stranger.did, friend.did))
            } returns Result.failure(IllegalStateException("Failed to add list members chunk (HTTP 500)"))

            val vm = loadedViewModel()
            val events = collectEvents(vm)

            vm.createListFromMembers()
            advanceUntilIdle()

            coVerify(exactly = 1) { listRepository.addMembersBatch(newListUri, listOf(stranger.did, friend.did)) }
            coVerify(exactly = 0) { listRepository.addMember(any(), any()) }
            assertEquals(2, events.size)
            assertTrue(events[0] is StarterPackEvent.Toast)
            assertEquals(StarterPackEvent.CreatedList(newListUri), events[1])
        }
}
