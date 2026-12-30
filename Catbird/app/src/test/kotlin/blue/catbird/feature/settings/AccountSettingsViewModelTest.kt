package blue.catbird.feature.settings

import blue.catbird.data.account.AccountInfo
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.BskyPreferences
import blue.catbird.data.prefs.model.FeedViewPrefs
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.data.prefs.model.ThreadViewPrefs
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.NetworkService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class AccountSettingsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createDefaultPreferences(): BskyPreferences =
        BskyPreferences(
            moderationPrefs =
                ModerationPrefs(
                    adultContentEnabled = false,
                    labels = emptyMap(),
                    labelersPrefs = emptyMap(),
                    labelers = emptyList(),
                    mutedWords = emptyList(),
                    hiddenPosts = emptySet(),
                ),
            savedFeeds = emptyList(),
            feedViewPrefs = FeedViewPrefs(),
            threadViewPrefs = ThreadViewPrefs(),
            interests = emptyList(),
            birthDate = LocalDate.of(1995, 5, 20).atStartOfDay(ZoneOffset.UTC).toInstant(),
            verificationHideBadges = false,
            postInteractionSettings = null,
            passthrough = emptyList(),
        )

    @Test
    fun `state exposes handle and did from session`() =
        runTest {
            val accountRepository = mockk<AccountRepository>(relaxed = true)
            val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)
            val networkService = mockk<NetworkService>(relaxed = true)

            val accountInfoFlow =
                MutableStateFlow<AccountInfo?>(
                    AccountInfo(
                        did = "did:plc:alice",
                        handle = "alice.catbird.blue",
                        email = "alice@example.com",
                        emailConfirmed = true,
                        emailAuthFactor = false,
                    ),
                )
            every { accountRepository.accountInfo } returns accountInfoFlow
            every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())

            val mockGatewaySession =
                GatewaySessionData(
                    did = "did:plc:alice",
                    gatewaySessionId = "session-123",
                    handle = "alice.catbird.blue",
                )
            every { sessionManager.getGatewaySession() } returns mockGatewaySession
            every { sessionManager.getSession() } returns null
            every { atProtoClient.getDid() } returns "did:plc:alice"
            every { networkService.getBaseUrl() } returns "https://api.catbird.blue"
            every { atProtoClient.networkService } returns networkService

            val viewModel =
                AccountSettingsViewModel(
                    accountRepository = accountRepository,
                    preferencesRepository = preferencesRepository,
                    authRepository = authRepository,
                    sessionManager = sessionManager,
                    atProtoClient = atProtoClient,
                )

            advanceUntilIdle()

            assertEquals("alice.catbird.blue", viewModel.uiState.value.handle)
            assertEquals("did:plc:alice", viewModel.uiState.value.did)
            assertEquals("alice@example.com", viewModel.uiState.value.email)
            assertTrue(viewModel.uiState.value.emailConfirmed)
        }

    @Test
    fun `submitVerifyCode confirms email and refreshes session`() =
        runTest {
            val accountRepository = mockk<AccountRepository>(relaxed = true)
            val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)
            val networkService = mockk<NetworkService>(relaxed = true)
            every { atProtoClient.networkService } returns networkService
            every { networkService.getBaseUrl() } returns "https://bsky.social"

            val accountInfoFlow =
                MutableStateFlow<AccountInfo?>(
                    AccountInfo(
                        did = "did:plc:alice",
                        handle = "alice.bsky.social",
                        email = "alice@example.com",
                        emailConfirmed = false,
                        emailAuthFactor = false,
                    ),
                )
            every { accountRepository.accountInfo } returns accountInfoFlow
            every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())
            coEvery { accountRepository.confirmEmail("alice@example.com", "12345") } returns AccountResult.Success(Unit)
            coEvery { accountRepository.refreshSessionInfo() } returns
                AccountResult.Success(
                    AccountInfo("did:plc:alice", "alice.bsky.social", "alice@example.com", true, false),
                )

            val viewModel =
                AccountSettingsViewModel(
                    accountRepository = accountRepository,
                    preferencesRepository = preferencesRepository,
                    authRepository = authRepository,
                    sessionManager = sessionManager,
                    atProtoClient = atProtoClient,
                )
            advanceUntilIdle()

            viewModel.submitVerifyCode("12345")
            advanceUntilIdle()

            coVerify(exactly = 1) { accountRepository.confirmEmail("alice@example.com", "12345") }
            assertEquals(EmailFlowState.Done, viewModel.uiState.value.emailFlow)
        }

    @Test
    fun `saveBirthDate delegates to PreferencesRepository`() =
        runTest {
            val accountRepository = mockk<AccountRepository>(relaxed = true)
            val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)
            val networkService = mockk<NetworkService>(relaxed = true)
            every { atProtoClient.networkService } returns networkService
            every { networkService.getBaseUrl() } returns "https://bsky.social"
            every { accountRepository.accountInfo } returns MutableStateFlow(null)
            every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())

            val targetDate = LocalDate.of(1990, 1, 15)
            coEvery { preferencesRepository.setBirthDate(targetDate) } returns Result.success(Unit)

            val viewModel =
                AccountSettingsViewModel(
                    accountRepository = accountRepository,
                    preferencesRepository = preferencesRepository,
                    authRepository = authRepository,
                    sessionManager = sessionManager,
                    atProtoClient = atProtoClient,
                )
            advanceUntilIdle()

            viewModel.saveBirthDate(targetDate)
            advanceUntilIdle()

            coVerify(exactly = 1) { preferencesRepository.setBirthDate(targetDate) }
        }

    @Test
    fun `sign-out calls AuthRepository logout`() =
        runTest {
            val accountRepository = mockk<AccountRepository>(relaxed = true)
            val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)
            val networkService = mockk<NetworkService>(relaxed = true)
            every { atProtoClient.networkService } returns networkService
            every { networkService.getBaseUrl() } returns "https://bsky.social"
            every { accountRepository.accountInfo } returns MutableStateFlow(null)
            every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())

            val viewModel =
                AccountSettingsViewModel(
                    accountRepository = accountRepository,
                    preferencesRepository = preferencesRepository,
                    authRepository = authRepository,
                    sessionManager = sessionManager,
                    atProtoClient = atProtoClient,
                )

            var signedOut = false
            viewModel.logout { signedOut = true }
            advanceUntilIdle()

            coVerify(exactly = 1) { authRepository.logout() }
            assertTrue(signedOut)
        }

    @Test
    fun `sign-out failure resets loading state and emits error toast`() =
        runTest {
            val accountRepository = mockk<AccountRepository>(relaxed = true)
            val preferencesRepository = mockk<PreferencesRepository>(relaxed = true)
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)
            val networkService = mockk<NetworkService>(relaxed = true)
            every { atProtoClient.networkService } returns networkService
            every { networkService.getBaseUrl() } returns "https://bsky.social"
            every { accountRepository.accountInfo } returns MutableStateFlow(null)
            every { preferencesRepository.preferences } returns MutableStateFlow(createDefaultPreferences())
            coEvery { authRepository.logout() } throws IllegalStateException("gateway teardown failed")

            val viewModel =
                AccountSettingsViewModel(
                    accountRepository = accountRepository,
                    preferencesRepository = preferencesRepository,
                    authRepository = authRepository,
                    sessionManager = sessionManager,
                    atProtoClient = atProtoClient,
                )

            val toasts = mutableListOf<String>()
            val collectJob =
                launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.toastEvents.collect { toasts.add(it) }
                }

            var signedOut = false
            viewModel.logout { signedOut = true }
            advanceUntilIdle()
            collectJob.cancel()

            assertFalse(signedOut)
            assertFalse(viewModel.uiState.value.isLoggingOut)
            assertEquals(1, toasts.size)
            assertTrue(toasts.first().isNotBlank())
        }
}
