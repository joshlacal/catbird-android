package blue.catbird.feature.home

import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.feed.SavedFeedsHydrator
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiError
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.feature.circles.data.CircleReadRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val hydrator: SavedFeedsHydrator = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val preferencesRepository: PreferencesRepository = mockk(relaxed = true)
    private val accountManager: AccountManager = mockk(relaxed = true)
    private val authRepository: AuthRepository = mockk(relaxed = true)
    private val profileRepository: ProfileRepository = mockk(relaxed = true)
    private val circleReadRepository: CircleReadRepository = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { authRepository.authState } returns MutableStateFlow(AuthState.Unauthenticated)
        every { authRepository.scopeUpgradeVersion } returns MutableStateFlow(0L)
        every { authRepository.pdsSupportsSpacesByDid } returns MutableStateFlow(emptyMap())
        every { settingsRepository.observeMlsChatEnabled() } returns flowOf(false)
        every { accountManager.accounts } returns MutableStateFlow(emptyList())
        every { accountManager.currentDid } returns MutableStateFlow(null)
        every { hydrator.savedFeedInfos() } returns flowOf(Result.success(emptyList()))
        every { settingsRepository.selectedFeedKey } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleFeedInfo(): FeedSourceInfo =
        FeedSourceInfo(
            savedFeed = null,
            descriptor = FeedDescriptor.Following,
            uri = "following",
            displayName = "Following",
            avatarUrl = null,
            creatorDid = null,
            creatorHandle = null,
            likeCount = null,
            acceptsInteractions = false,
            generatorDid = null,
            contentMode = null,
        )

    @Test
    fun `pinned feeds failure surfaces UiError instead of empty state and recovers on retry`() =
        runTest {
            val rawFailure = UnknownHostException("Unable to resolve host bsky.social internal-secret")
            val pinnedFeed = sampleFeedInfo()
            every { hydrator.pinnedFeedInfos() } returnsMany
                listOf(
                    flowOf(Result.failure(rawFailure)),
                    flowOf(Result.success(listOf(pinnedFeed))),
                )

            val viewModel =
                HomeViewModel(
                    hydrator = hydrator,
                    settingsRepository = settingsRepository,
                    preferencesRepository = preferencesRepository,
                    accountManager = accountManager,
                    authRepository = authRepository,
                    profileRepository = profileRepository,
                    circleReadRepository = circleReadRepository,
                )
            advanceUntilIdle()

            val errorState = viewModel.uiState.value
            assertFalse(errorState.isLoading)
            assertFalse(errorState.noFeedsPinned)
            val error = errorState.pinnedFeedsError
            assertNotNull(error)
            assertEquals(UiError.Kind.OFFLINE, error!!.kind)
            assertTrue(error.isRetryable)
            assertFalse(error.message.contains("UnknownHostException"))
            assertFalse(error.message.contains("internal-secret"))

            viewModel.retryPinnedFeeds()
            advanceUntilIdle()

            val recovered = viewModel.uiState.value
            assertFalse(recovered.isLoading)
            assertNull(recovered.pinnedFeedsError)
            assertFalse(recovered.noFeedsPinned)
            assertEquals(listOf(pinnedFeed), recovered.pinnedFeeds)
        }

    @Test
    fun `empty pinned feeds result sets noFeedsPinned without error`() =
        runTest {
            every { hydrator.pinnedFeedInfos() } returns flowOf(Result.success(emptyList()))

            val viewModel =
                HomeViewModel(
                    hydrator = hydrator,
                    settingsRepository = settingsRepository,
                    preferencesRepository = preferencesRepository,
                    accountManager = accountManager,
                    authRepository = authRepository,
                    profileRepository = profileRepository,
                    circleReadRepository = circleReadRepository,
                )
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertTrue(state.noFeedsPinned)
            assertNull(state.pinnedFeedsError)
            assertTrue(state.pinnedFeeds.isEmpty())
        }

    @Test
    fun `fetches active profile when avatar is cached but follow progress is unhydrated`() =
        runTest {
            val did = "did:plc:established"
            every { authRepository.authState } returns MutableStateFlow(AuthState.Authenticated(did))
            every { accountManager.accounts } returns
                MutableStateFlow(
                    listOf(
                        Account(
                            did = did,
                            handle = "established.bsky.social",
                            avatarUrl = "https://cdn.example/avatar.jpg",
                        ),
                    ),
                )
            every { accountManager.currentDid } returns MutableStateFlow(did)
            every { settingsRepository.isFollowProgressHydrated(did) } returns false
            every { hydrator.pinnedFeedInfos() } returns flowOf(Result.success(emptyList()))
            coEvery { profileRepository.getProfile(did) } returns
                Result.success(
                    ProfileDetailed(
                        did = did,
                        handle = "established.bsky.social",
                        displayName = "Established",
                        avatarUrl = "https://cdn.example/avatar.jpg",
                        bannerUrl = null,
                        description = null,
                        followersCount = 100,
                        followsCount = 42,
                        postsCount = 10,
                    ),
                )

            HomeViewModel(
                hydrator = hydrator,
                settingsRepository = settingsRepository,
                preferencesRepository = preferencesRepository,
                accountManager = accountManager,
                authRepository = authRepository,
                profileRepository = profileRepository,
                circleReadRepository = circleReadRepository,
            )
            advanceUntilIdle()

            coVerify(exactly = 1) { profileRepository.getProfile(did) }
        }

    @Test
    fun `skips active profile fetch when avatar is cached and follow progress is hydrated`() =
        runTest {
            val did = "did:plc:hydrated"
            every { authRepository.authState } returns MutableStateFlow(AuthState.Authenticated(did))
            every { accountManager.accounts } returns
                MutableStateFlow(
                    listOf(
                        Account(
                            did = did,
                            handle = "hydrated.bsky.social",
                            avatarUrl = "https://cdn.example/avatar.jpg",
                        ),
                    ),
                )
            every { accountManager.currentDid } returns MutableStateFlow(did)
            every { settingsRepository.isFollowProgressHydrated(did) } returns true
            every { hydrator.pinnedFeedInfos() } returns flowOf(Result.success(emptyList()))

            HomeViewModel(
                hydrator = hydrator,
                settingsRepository = settingsRepository,
                preferencesRepository = preferencesRepository,
                accountManager = accountManager,
                authRepository = authRepository,
                profileRepository = profileRepository,
                circleReadRepository = circleReadRepository,
            )
            advanceUntilIdle()

            coVerify(exactly = 0) { profileRepository.getProfile(any()) }
        }
}
