package blue.catbird.feature.settings

import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfilePage
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.services.feed.ProfileShadowManager
import blue.catbird.services.feed.ShadowUri
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class ModerationSettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val moderationRepository: ModerationRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val profileShadowManager = ProfileShadowManager()
    private val profile1 =
        ModerationProfile(
            did = "did:plc:1",
            handle = "alice.bsky.social",
            displayName = "Alice",
            avatarUrl = null,
        )
    private val profile2 =
        ModerationProfile(
            did = "did:plc:2",
            handle = "bob.bsky.social",
            displayName = "Bob",
            avatarUrl = null,
        )
    private val profile3 =
        ModerationProfile(
            did = "did:plc:3",
            handle = "carol.bsky.social",
            displayName = "Carol",
            avatarUrl = null,
        )
    private val profile4 =
        ModerationProfile(
            did = "did:plc:4",
            handle = "dave.bsky.social",
            displayName = "Dave",
            avatarUrl = null,
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)

        coEvery { moderationRepository.getMutedAccounts(any()) } returns
            Result.success(
                ProfilePage(profiles = listOf(profile1), cursor = null),
            )
        coEvery { moderationRepository.getBlockedAccounts(any()) } returns
            Result.success(
                ProfilePage(profiles = listOf(profile2), cursor = null),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initialization loads muted and blocked accounts`() =
        runTest {
            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(listOf(profile1), state.mutedProfiles)
            assertEquals(listOf(profile2), state.blockedProfiles)
        }

    @Test
    fun `unmute removes row optimistically and calls repository`() =
        runTest {
            coEvery { moderationRepository.unmuteActor(profile1.did) } returns Result.success(Unit)

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.unmuteUser(profile1)
            // Since it's optimistic, it should immediately be removed from the list even before we advance dispatcher
            assertTrue(
                viewModel.uiState.value.mutedProfiles
                    .isEmpty(),
            )

            advanceUntilIdle()
            coVerify(exactly = 1) { moderationRepository.unmuteActor(profile1.did) }
            assertTrue(
                viewModel.uiState.value.mutedProfiles
                    .isEmpty(),
            )
            assertNull(viewModel.uiState.value.actionError)
        }

    @Test
    fun `unmute failure restores row and sets error`() =
        runTest {
            coEvery { moderationRepository.unmuteActor(profile1.did) } returns
                Result.failure(
                    Exception("Unmute failed"),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.unmuteUser(profile1)
            assertTrue(
                viewModel.uiState.value.mutedProfiles
                    .isEmpty(),
            )

            advanceUntilIdle()
            coVerify(exactly = 1) { moderationRepository.unmuteActor(profile1.did) }
            assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)
            assertEquals("We couldn't unmute this user right now. Please try again.", viewModel.uiState.value.actionError)
            assertNull(viewModel.uiState.value.mutedLoadError)
        }

    private fun detailedProfile(
        profile: ModerationProfile,
        blockUri: String,
    ) = ProfileDetailed(
        did = profile.did,
        handle = profile.handle,
        displayName = profile.displayName,
        description = null,
        avatarUrl = null,
        bannerUrl = null,
        followersCount = 0,
        followsCount = 0,
        postsCount = 0,
        viewer = ProfileViewerState(blocking = blockUri),
        labels = emptyList(),
        indexedAt = null,
    )

    @Test
    fun `unblock removes row optimistically fetches profile and calls repository`() =
        runTest {
            val mockProfileDetailed = detailedProfile(profile2, "at://did:plc:my/app.bsky.graph.block/block-rkey")
            coEvery { profileRepository.getProfile(profile2.did) } returns Result.success(mockProfileDetailed)
            coEvery { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") } returns Result.success(Unit)

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.unblockUser(profile2)
            assertTrue(
                viewModel.uiState.value.blockedProfiles
                    .isEmpty(),
            )

            advanceUntilIdle()
            coVerify(exactly = 1) { profileRepository.getProfile(profile2.did) }
            coVerify(exactly = 1) { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") }
            assertTrue(
                viewModel.uiState.value.blockedProfiles
                    .isEmpty(),
            )
            assertNull(viewModel.uiState.value.actionError)
        }

    @Test
    fun `unblock failure to fetch profile restores row and sets error`() =
        runTest {
            coEvery { profileRepository.getProfile(profile2.did) } returns
                Result.failure(
                    Exception("Profile fetch failed"),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.unblockUser(profile2)
            assertTrue(
                viewModel.uiState.value.blockedProfiles
                    .isEmpty(),
            )

            advanceUntilIdle()
            coVerify(exactly = 1) { profileRepository.getProfile(profile2.did) }
            coVerify(exactly = 0) { moderationRepository.unblockActor(any()) }
            assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
            assertEquals("We couldn't fetch this profile to unblock right now. Please try again.", viewModel.uiState.value.actionError)
        }

    @Test
    fun `unblock failure to delete record restores row and sets error`() =
        runTest {
            val mockProfileDetailed = detailedProfile(profile2, "at://did:plc:my/app.bsky.graph.block/block-rkey")
            coEvery { profileRepository.getProfile(profile2.did) } returns Result.success(mockProfileDetailed)
            coEvery { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") } returns
                Result.failure(
                    Exception("Delete record failed"),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.unblockUser(profile2)
            assertTrue(
                viewModel.uiState.value.blockedProfiles
                    .isEmpty(),
            )

            advanceUntilIdle()
            coVerify(exactly = 1) { profileRepository.getProfile(profile2.did) }
            coVerify(exactly = 1) { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/block-rkey") }
            assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
            assertEquals("We couldn't unblock this user right now. Please try again.", viewModel.uiState.value.actionError)
            assertNull(viewModel.uiState.value.blockedLoadError)
        }

    @Test
    fun `loadMoreMuted appends next page using cursor and stops when exhausted`() =
        runTest {
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1), cursor = "muted-cursor-1"),
                )
            coEvery { moderationRepository.getMutedAccounts("muted-cursor-1") } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile3), cursor = null),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)
            assertEquals("muted-cursor-1", viewModel.uiState.value.mutedCursor)
            assertTrue(viewModel.uiState.value.mutedHasMore)

            viewModel.loadMoreMuted()
            advanceUntilIdle()

            assertEquals(listOf(profile1, profile3), viewModel.uiState.value.mutedProfiles)
            assertNull(viewModel.uiState.value.mutedCursor)
            assertFalse(viewModel.uiState.value.mutedHasMore)

            // Calling loadMoreMuted again when mutedHasMore is false should be a no-op
            viewModel.loadMoreMuted()
            advanceUntilIdle()
            coVerify(exactly = 1) { moderationRepository.getMutedAccounts(null) }
            coVerify(exactly = 1) { moderationRepository.getMutedAccounts("muted-cursor-1") }
        }

    @Test
    fun `loadMoreBlocked appends next page using cursor and stops when exhausted`() =
        runTest {
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile2), cursor = "blocked-cursor-1"),
                )
            coEvery { moderationRepository.getBlockedAccounts("blocked-cursor-1") } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile4), cursor = null),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
            assertEquals("blocked-cursor-1", viewModel.uiState.value.blockedCursor)
            assertTrue(viewModel.uiState.value.blockedHasMore)

            viewModel.loadMoreBlocked()
            advanceUntilIdle()

            assertEquals(listOf(profile2, profile4), viewModel.uiState.value.blockedProfiles)
            assertNull(viewModel.uiState.value.blockedCursor)
            assertFalse(viewModel.uiState.value.blockedHasMore)

            viewModel.loadMoreBlocked()
            advanceUntilIdle()
            coVerify(exactly = 1) { moderationRepository.getBlockedAccounts(null) }
            coVerify(exactly = 1) { moderationRepository.getBlockedAccounts("blocked-cursor-1") }
        }

    @Test
    fun `active load job guards ignore duplicate loadMore calls for muted and blocked`() =
        runTest {
            val mutedNextPage = CompletableDeferred<Result<ProfilePage>>()
            val blockedNextPage = CompletableDeferred<Result<ProfilePage>>()

            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1), cursor = "m-1"),
                )
            coEvery { moderationRepository.getMutedAccounts("m-1") } coAnswers { mutedNextPage.await() }
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile2), cursor = "b-1"),
                )
            coEvery { moderationRepository.getBlockedAccounts("b-1") } coAnswers { blockedNextPage.await() }

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.loadMoreMuted()
            viewModel.loadMoreBlocked()
            runCurrent()

            assertTrue(viewModel.uiState.value.isMutedLoadingMore)
            assertTrue(viewModel.uiState.value.isBlockedLoadingMore)

            // Duplicate calls while jobs are active must be ignored
            viewModel.loadMoreMuted()
            viewModel.loadMuted(reset = false)
            viewModel.loadMoreBlocked()
            viewModel.loadBlocked(reset = false)
            runCurrent()

            mutedNextPage.complete(Result.success(ProfilePage(profiles = listOf(profile3), cursor = null)))
            blockedNextPage.complete(Result.success(ProfilePage(profiles = listOf(profile4), cursor = null)))
            advanceUntilIdle()

            coVerify(exactly = 1) { moderationRepository.getMutedAccounts("m-1") }
            coVerify(exactly = 1) { moderationRepository.getBlockedAccounts("b-1") }
            assertEquals(listOf(profile1, profile3), viewModel.uiState.value.mutedProfiles)
            assertEquals(listOf(profile2, profile4), viewModel.uiState.value.blockedProfiles)
            assertFalse(viewModel.uiState.value.isMutedLoadingMore)
            assertFalse(viewModel.uiState.value.isBlockedLoadingMore)
        }

    @Test
    fun `concurrent initial loads complete independently without cancelling each other`() =
        runTest {
            val mutedDeferred = CompletableDeferred<Result<ProfilePage>>()
            val blockedDeferred = CompletableDeferred<Result<ProfilePage>>()

            coEvery { moderationRepository.getMutedAccounts(null) } coAnswers { mutedDeferred.await() }
            coEvery { moderationRepository.getBlockedAccounts(null) } coAnswers { blockedDeferred.await() }

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            runCurrent()

            assertTrue(viewModel.uiState.value.isMutedLoading)
            assertTrue(viewModel.uiState.value.isBlockedLoading)

            // Complete blocked first, then muted
            blockedDeferred.complete(Result.success(ProfilePage(profiles = listOf(profile2), cursor = null)))
            runCurrent()
            assertFalse(viewModel.uiState.value.isBlockedLoading)
            assertTrue(viewModel.uiState.value.isMutedLoading)
            assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)

            mutedDeferred.complete(Result.success(ProfilePage(profiles = listOf(profile1), cursor = null)))
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isMutedLoading)
            assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)
            assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
        }

    @Test
    fun `resetting muted load does not cancel active blocked load`() =
        runTest {
            val blockedDeferred = CompletableDeferred<Result<ProfilePage>>()
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1), cursor = null),
                )
            coEvery { moderationRepository.getBlockedAccounts(null) } coAnswers { blockedDeferred.await() }

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            runCurrent()

            assertTrue(viewModel.uiState.value.isBlockedLoading)

            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile3), cursor = null),
                )
            viewModel.loadMuted(reset = true)
            runCurrent()

            // Blocked load should still be active and complete normally
            assertTrue(viewModel.uiState.value.isBlockedLoading)
            blockedDeferred.complete(Result.success(ProfilePage(profiles = listOf(profile2), cursor = null)))
            advanceUntilIdle()

            assertEquals(listOf(profile3), viewModel.uiState.value.mutedProfiles)
            assertEquals(listOf(profile2), viewModel.uiState.value.blockedProfiles)
            assertFalse(viewModel.uiState.value.isBlockedLoading)
        }

    @Test
    fun `load failure for muted accounts clears loading flags and sets error`() =
        runTest {
            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.failure(
                    Exception("Muted load failed"),
                )

            viewModel.loadMuted(reset = true)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isMutedLoading)
            assertFalse(state.isMutedLoadingMore)
            assertEquals(
                "We couldn't load your muted accounts right now. Please try again.",
                state.mutedLoadError?.message,
            )
            assertNull(state.blockedLoadError)
            assertNull(state.actionError)
        }

    @Test
    fun `load failure for blocked accounts clears loading flags and sets error`() =
        runTest {
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.failure(
                    Exception("Blocked load failed"),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isBlockedLoading)
            assertFalse(state.isBlockedLoadingMore)
            assertTrue(state.blockedProfiles.isEmpty())
            assertEquals(
                "We couldn't load your blocked accounts right now. Please try again.",
                state.blockedLoadError?.message,
            )
            assertNull(state.mutedLoadError)
            assertNull(state.actionError)
        }

    @Test
    fun `unmute rollback clamps out of bounds index when list shrinks before failure`() =
        runTest {
            val unmuteProfile3 = CompletableDeferred<Result<Unit>>()
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1, profile2, profile3), cursor = null),
                )
            coEvery { moderationRepository.unmuteActor(profile3.did) } coAnswers { unmuteProfile3.await() }
            coEvery { moderationRepository.unmuteActor(profile1.did) } returns Result.success(Unit)
            coEvery { moderationRepository.unmuteActor(profile2.did) } returns Result.success(Unit)

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            // Remove profile3 at index 2 (in-flight), then remove profile1 and profile2 so list becomes empty
            viewModel.unmuteUser(profile3)
            viewModel.unmuteUser(profile1)
            viewModel.unmuteUser(profile2)
            runCurrent()
            assertTrue(
                viewModel.uiState.value.mutedProfiles
                    .isEmpty(),
            )

            // Failing profile3 must clamp index 2 to 0 without throwing IndexOutOfBoundsException
            unmuteProfile3.complete(Result.failure(Exception("Unmute failed")))
            advanceUntilIdle()

            assertEquals(listOf(profile3), viewModel.uiState.value.mutedProfiles)
            assertEquals(true, profileShadowManager.shadow(profile3.did)?.muted)
            assertEquals("We couldn't unmute this user right now. Please try again.", viewModel.uiState.value.actionError)
        }

    @Test
    fun `unmute rollback skips duplicate insertion if profile already exists in state`() =
        runTest {
            val unmuteProfile1 = CompletableDeferred<Result<Unit>>()
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1), cursor = null),
                )
            coEvery { moderationRepository.unmuteActor(profile1.did) } coAnswers { unmuteProfile1.await() }

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.unmuteUser(profile1)
            assertTrue(
                viewModel.uiState.value.mutedProfiles
                    .isEmpty(),
            )

            // Reload repopulates profile1 while unmute is still in-flight
            viewModel.loadMuted(reset = true)
            runCurrent()
            assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)

            unmuteProfile1.complete(Result.failure(Exception("Unmute failed")))
            advanceUntilIdle()

            assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)
            assertEquals("We couldn't unmute this user right now. Please try again.", viewModel.uiState.value.actionError)
        }

    @Test
    fun `unblock rollback clamps out of bounds index and restores pending shadow`() =
        runTest {
            val fetchProfile4 = CompletableDeferred<Result<ProfileDetailed>>()
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile2, profile4), cursor = null),
                )
            coEvery { profileRepository.getProfile(profile4.did) } coAnswers { fetchProfile4.await() }
            coEvery { profileRepository.getProfile(profile2.did) } returns
                Result.success(detailedProfile(profile2, "at://did:plc:my/app.bsky.graph.block/rkey-2"))
            coEvery { moderationRepository.unblockActor("at://did:plc:my/app.bsky.graph.block/rkey-2") } returns Result.success(Unit)

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            // Remove profile4 at index 1 (in-flight), then remove profile2 so list becomes empty
            viewModel.unblockUser(profile4)
            viewModel.unblockUser(profile2)
            runCurrent()
            assertTrue(
                viewModel.uiState.value.blockedProfiles
                    .isEmpty(),
            )

            fetchProfile4.complete(Result.failure(Exception("Profile fetch failed")))
            advanceUntilIdle()

            assertEquals(listOf(profile4), viewModel.uiState.value.blockedProfiles)
            assertEquals(ShadowUri.Pending, profileShadowManager.shadow(profile4.did)?.blockingUri)
            assertEquals("We couldn't fetch this profile to unblock right now. Please try again.", viewModel.uiState.value.actionError)
        }

    @Test
    fun `overlapping pages keep unique row keys and repeated cursors terminate pagination`() =
        runTest {
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1, profile2), cursor = "muted-cursor-1"),
                )
            coEvery { moderationRepository.getMutedAccounts("muted-cursor-1") } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile2, profile3), cursor = "muted-cursor-1"),
                )
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile2, profile3), cursor = "blocked-cursor-1"),
                )
            coEvery { moderationRepository.getBlockedAccounts("blocked-cursor-1") } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile3, profile4), cursor = "blocked-cursor-1"),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.mutedHasMore)
            assertTrue(viewModel.uiState.value.blockedHasMore)

            viewModel.loadMoreMuted()
            viewModel.loadMoreBlocked()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(listOf(profile1, profile2, profile3), state.mutedProfiles)
            assertEquals(listOf(profile1.did, profile2.did, profile3.did), state.mutedProfiles.map { it.did })
            assertFalse(state.mutedHasMore)

            assertEquals(listOf(profile2, profile3, profile4), state.blockedProfiles)
            assertEquals(listOf(profile2.did, profile3.did, profile4.did), state.blockedProfiles.map { it.did })
            assertFalse(state.blockedHasMore)

            // Repeated cursor terminated pagination; further loadMore calls are no-ops
            viewModel.loadMoreMuted()
            viewModel.loadMoreBlocked()
            advanceUntilIdle()

            coVerify(exactly = 1) { moderationRepository.getMutedAccounts("muted-cursor-1") }
            coVerify(exactly = 1) { moderationRepository.getBlockedAccounts("blocked-cursor-1") }
        }

    @Test
    fun `blank cursors terminate pagination on muted and blocked lists`() =
        runTest {
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile1), cursor = "   "),
                )
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.success(
                    ProfilePage(profiles = listOf(profile2), cursor = ""),
                )

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.mutedHasMore)
            assertFalse(viewModel.uiState.value.blockedHasMore)

            viewModel.loadMoreMuted()
            viewModel.loadMoreBlocked()
            advanceUntilIdle()

            coVerify(exactly = 1) { moderationRepository.getMutedAccounts(any()) }
            coVerify(exactly = 1) { moderationRepository.getBlockedAccounts(any()) }
        }

    @Test
    fun `initial load offline error recovers on retry without affecting other tab`() =
        runTest {
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.failure(UnknownHostException("offline"))
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.success(ProfilePage(profiles = listOf(profile2), cursor = null))

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            val failedState = viewModel.uiState.value
            assertEquals(UiError.Kind.OFFLINE, failedState.mutedLoadError?.kind)
            assertTrue(failedState.mutedLoadError?.isRetryable == true)
            assertNull(failedState.blockedLoadError)
            assertEquals(listOf(profile2), failedState.blockedProfiles)

            // Retry recovers
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(ProfilePage(profiles = listOf(profile1), cursor = null))
            viewModel.loadMuted(reset = true)
            advanceUntilIdle()

            val recoveredState = viewModel.uiState.value
            assertNull(recoveredState.mutedLoadError)
            assertEquals(listOf(profile1), recoveredState.mutedProfiles)
        }

    @Test
    fun `pagination failure preserves loaded rows sets loadMoreError and recovers on retry`() =
        runTest {
            coEvery { moderationRepository.getMutedAccounts(null) } returns
                Result.success(ProfilePage(profiles = listOf(profile1), cursor = "muted-page-2"))
            coEvery { moderationRepository.getMutedAccounts("muted-page-2") } returns
                Result.failure(SocketTimeoutException("timed out"))

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            viewModel.loadMoreMuted()
            advanceUntilIdle()

            val failedState = viewModel.uiState.value
            assertEquals(listOf(profile1), failedState.mutedProfiles)
            assertEquals(UiError.Kind.TIMEOUT, failedState.mutedLoadMoreError?.kind)
            assertNull(failedState.mutedLoadError)
            assertNull(failedState.actionError)
            assertTrue(failedState.mutedHasMore)

            // Retry failed page
            coEvery { moderationRepository.getMutedAccounts("muted-page-2") } returns
                Result.success(ProfilePage(profiles = listOf(profile3), cursor = null))
            viewModel.loadMoreMuted()
            advanceUntilIdle()

            val recoveredState = viewModel.uiState.value
            assertEquals(listOf(profile1, profile3), recoveredState.mutedProfiles)
            assertNull(recoveredState.mutedLoadMoreError)
            assertFalse(recoveredState.mutedHasMore)
        }

    @Test
    fun `auth error maps to non-retryable UiError Kind AUTH`() =
        runTest {
            coEvery { moderationRepository.getBlockedAccounts(null) } returns
                Result.failure(GatewayException.SessionExpired())

            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(UiError.Kind.AUTH, state.blockedLoadError?.kind)
            assertEquals(false, state.blockedLoadError?.isRetryable)
            assertEquals("Sign in again", state.blockedLoadError?.title)
        }

    @Test
    fun `pull to refresh failure preserves existing profiles and sets refresh flag cleanly`() =
        runTest {
            val viewModel = ModerationSettingsViewModel(moderationRepository, profileRepository, profileShadowManager)
            advanceUntilIdle()
            assertEquals(listOf(profile1), viewModel.uiState.value.mutedProfiles)

            val refreshDeferred = CompletableDeferred<Result<ProfilePage>>()
            coEvery { moderationRepository.getMutedAccounts(null) } coAnswers { refreshDeferred.await() }

            viewModel.refreshMuted()
            runCurrent()
            assertTrue(viewModel.uiState.value.isMutedRefreshing)
            assertFalse(viewModel.uiState.value.isMutedLoading)

            refreshDeferred.complete(Result.failure(IllegalStateException("HTTP 503")))
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isMutedRefreshing)
            assertEquals(listOf(profile1), state.mutedProfiles)
            assertEquals(UiError.Kind.SERVER, state.mutedLoadError?.kind)

            viewModel.dismissLoadError(ModerationTab.MUTED)
            assertNull(viewModel.uiState.value.mutedLoadError)
        }
}
