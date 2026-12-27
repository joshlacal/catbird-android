package blue.catbird.feature.settings

import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfilePage
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.services.feed.ProfileShadowManager
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationSettingsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val moderationRepository: ModerationRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val profileShadowManager = ProfileShadowManager()
    private val profile1 = ModerationProfile(
        did = "did:plc:1",
        handle = "alice.bsky.social",
        displayName = "Alice",
        avatarUrl = null
    )
    private val profile2 = ModerationProfile(
        did = "did:plc:2",
        handle = "bob.bsky.social",
        displayName = "Bob",
        avatarUrl = null
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        
        coEvery { moderationRepository.getMutedAccounts(any()) } returns Result.success(
            ProfilePage(profiles = listOf(profile1), cursor = null)
        )
        coEvery { moderationRepository.getBlockedAccounts(any()) } returns Result.success(
            ProfilePage(profiles = listOf(profile2), cursor = null)
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initialization loads muted and blocked accounts`() = runTest {
        val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf(profile1), state.mutedProfiles)
        assertEquals(listOf(profile2), state.blockedProfiles)
    }

    @Test
    fun `unmute removes row optimistically and calls repository`() = runTest {
        coEvery { moderationRepository.unmuteActor(profile1.did) } returns Result.success(Unit)

        val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
        advanceUntilIdle()

        viewModel.unmuteUser(profile1)
        // Since it's optimistic, it should immediately be removed from the list even before we advance dispatcher
        assertTrue(viewModel.uiState.value.mutedProfiles.isEmpty())

        advanceUntilIdle()
        coVerify(exactly = 1) { moderationRepository.unmuteActor(profile1.did) }
        assertTrue(viewModel.uiState.value.mutedProfiles.isEmpty())
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `unmute failure restores row and sets error`() = runTest {
        coEvery { moderationRepository.unmuteActor(profile1.did) } returns Result.failure(
            Exception("Unmute failed")
        )

        val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
        advanceUntilIdle()

        viewModel.unmuteUser(profile1)
        assertTrue(viewModel.uiState.value.mutedProfiles.isEmpty())

        advanceUntilIdle()
        coVerify(exactly = 1) { moderationRepository.unmuteActor(profile1.did) }
        assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)
        assertEquals("We couldn't unmute this user right now. Please try again.", viewModel.uiState.value.error)
    }

    @Test
    fun `unblock removes row optimistically fetches profile and calls repository`() = runTest {
        val mockProfileDetailed = ProfileDetailed(
            did = profile2.did,
            handle = profile2.handle,
            displayName = profile2.displayName,
            description = null,
            avatarUrl = null,
            bannerUrl = null,
            followersCount = 0,
            followsCount = 0,
            postsCount = 0,
            viewer = ProfileViewerState(blocking = "at://did:plc:my/app.bsky.graph.block/block-rkey"),
            labels = emptyList(),
            indexedAt = null
        )
        coEvery { profileRepository.getProfile(profile2.did) } returns Result.success(mockProfileDetailed)
        coEvery { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") } returns Result.success(Unit)

        val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
        advanceUntilIdle()

        viewModel.unblockUser(profile2)
        assertTrue(viewModel.uiState.value.blockedProfiles.isEmpty())

        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.getProfile(profile2.did) }
        coVerify(exactly = 1) { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") }
        assertTrue(viewModel.uiState.value.blockedProfiles.isEmpty())
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `unblock failure to fetch profile restores row and sets error`() = runTest {
        coEvery { profileRepository.getProfile(profile2.did) } returns Result.failure(
            Exception("Profile fetch failed")
        )

        val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
        advanceUntilIdle()

        viewModel.unblockUser(profile2)
        assertTrue(viewModel.uiState.value.blockedProfiles.isEmpty())

        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.getProfile(profile2.did) }
        coVerify(exactly = 0) { moderationRepository.unblockActor(any()) }
        assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
        assertEquals("We couldn't fetch this profile to unblock right now. Please try again.", viewModel.uiState.value.error)
    }

    @Test
    fun `unblock failure to delete record restores row and sets error`() = runTest {
        val mockProfileDetailed = ProfileDetailed(
            did = profile2.did,
            handle = profile2.handle,
            displayName = profile2.displayName,
            description = null,
            avatarUrl = null,
            bannerUrl = null,
            followersCount = 0,
            followsCount = 0,
            postsCount = 0,
            viewer = ProfileViewerState(blocking = "at://did:plc:my/app.bsky.graph.block/block-rkey"),
            labels = emptyList(),
            indexedAt = null
        )
        coEvery { profileRepository.getProfile(profile2.did) } returns Result.success(mockProfileDetailed)
        coEvery { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") } returns Result.failure(
            Exception("Delete record failed")
        )

        val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
        advanceUntilIdle()

        viewModel.unblockUser(profile2)
        assertTrue(viewModel.uiState.value.blockedProfiles.isEmpty())

        advanceUntilIdle()
        coVerify(exactly = 1) { profileRepository.getProfile(profile2.did) }
        coVerify(exactly = 1) { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") }
        assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
        assertEquals("We couldn't unblock this user right now. Please try again.", viewModel.uiState.value.error)
    }
}
