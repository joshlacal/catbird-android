package blue.catbird.feature.settings.privacy

import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountInfo
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.account.NotificationDeclarationRepository
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SelfProfileRecord
import blue.catbird.data.settings.AppLockTimeout
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.security.BiometricAuthManager
import blue.catbird.security.BiometricStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PrivacySecurityViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var accountRepository: AccountRepository
    private lateinit var notificationDeclarationRepository: NotificationDeclarationRepository
    private lateinit var profileRepository: ProfileRepository
    private lateinit var accountManager: AccountManager
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var biometricAuthManager: BiometricAuthManager
    private lateinit var accountInfoFlow: MutableStateFlow<AccountInfo?>
    private lateinit var currentDidFlow: MutableStateFlow<String?>
    private lateinit var appLockEnabledFlow: MutableStateFlow<Boolean>
    private lateinit var appLockTimeoutFlow: MutableStateFlow<AppLockTimeout>
    private lateinit var lockScopeFlow: MutableStateFlow<LockScope>
    private lateinit var mlsChatLockEnabledFlow: MutableStateFlow<Boolean>

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        accountRepository = mockk(relaxed = true)
        notificationDeclarationRepository = mockk(relaxed = true)
        profileRepository = mockk(relaxed = true)
        accountManager = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        biometricAuthManager = mockk(relaxed = true)

        accountInfoFlow =
            MutableStateFlow(
                AccountInfo(
                    did = "did:plc:alice",
                    handle = "alice.catbird.blue",
                    email = "alice@example.com",
                    emailConfirmed = true,
                    emailAuthFactor = false,
                ),
            )
        currentDidFlow = MutableStateFlow("did:plc:alice")
        appLockEnabledFlow = MutableStateFlow(false)
        appLockTimeoutFlow = MutableStateFlow(AppLockTimeout.IMMEDIATELY)
        lockScopeFlow = MutableStateFlow(LockScope.ENTIRE_APP)
        mlsChatLockEnabledFlow = MutableStateFlow(false)

        every { accountRepository.accountInfo } returns accountInfoFlow
        every { accountManager.currentDid } returns currentDidFlow
        every { settingsRepository.isAppLockEnabled } answers { appLockEnabledFlow.value }
        every { settingsRepository.isAppLockEnabled = any() } answers { appLockEnabledFlow.value = firstArg() }
        every { settingsRepository.observeIsAppLockEnabled() } returns appLockEnabledFlow
        every { settingsRepository.appLockTimeout } answers { appLockTimeoutFlow.value }
        every { settingsRepository.appLockTimeout = any() } answers { appLockTimeoutFlow.value = firstArg() }
        every { settingsRepository.observeAppLockTimeout() } returns appLockTimeoutFlow
        every { settingsRepository.lockScope } answers { lockScopeFlow.value }
        every { settingsRepository.lockScope = any() } answers { lockScopeFlow.value = firstArg() }
        every { settingsRepository.observeLockScope() } returns lockScopeFlow
        every { settingsRepository.isMlsChatLockEnabled } answers { mlsChatLockEnabledFlow.value }
        every { settingsRepository.isMlsChatLockEnabled = any() } answers { mlsChatLockEnabledFlow.value = firstArg() }
        every { settingsRepository.observeIsMlsChatLockEnabled() } returns mlsChatLockEnabledFlow
        every { biometricAuthManager.checkBiometricAvailability() } returns BiometricStatus.Available
        coEvery { accountRepository.refreshSessionInfo() } returns AccountResult.Success(accountInfoFlow.value!!)
        coEvery { notificationDeclarationRepository.get("did:plc:alice") } returns AccountResult.Success("followers")
        coEvery { profileRepository.getSelfProfileRecord() } returns
            Result.success(SelfProfileRecord(cid = "cid1", record = buildJsonObject {}))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): PrivacySecurityViewModel =
        PrivacySecurityViewModel(
            accountRepository = accountRepository,
            notificationDeclarationRepository = notificationDeclarationRepository,
            profileRepository = profileRepository,
            accountManager = accountManager,
            settingsRepository = settingsRepository,
            biometricAuthManager = biometricAuthManager,
        )

    @Test
    fun `enable 2FA with unverified email sets Error state and emits toast`() =
        runTest {
            accountInfoFlow.value = accountInfoFlow.value!!.copy(emailConfirmed = false)
            val viewModel = createViewModel()
            val toasts = mutableListOf<String>()
            val collectJob = launch { viewModel.toastEvents.collect { toasts.add(it) } }
            advanceUntilIdle()

            viewModel.toggle2FA(enable = true)
            advanceUntilIdle()

            val state = viewModel.uiState.value.twoFaFlow
            assertTrue("Expected EmailFlowState.Error, got $state", state is EmailFlowState.Error)
            assertEquals(
                "Please verify your email before enabling Two-Factor Authentication.",
                (state as EmailFlowState.Error).message,
            )
            assertEquals(
                listOf("Please verify your email before enabling Two-Factor Authentication."),
                toasts,
            )
            collectJob.cancel()
        }

    @Test
    fun `enable 2FA API failure sets Error state and emits toast`() =
        runTest {
            coEvery {
                accountRepository.updateEmail(email = "alice@example.com", token = null, emailAuthFactor = true)
            } returns AccountResult.Failure(AccountError.UNKNOWN, "Server unavailable")

            val viewModel = createViewModel()
            val toasts = mutableListOf<String>()
            val collectJob = launch { viewModel.toastEvents.collect { toasts.add(it) } }
            advanceUntilIdle()

            viewModel.toggle2FA(enable = true)
            advanceUntilIdle()

            val state = viewModel.uiState.value.twoFaFlow
            assertTrue(state is EmailFlowState.Error)
            assertEquals("Server unavailable", (state as EmailFlowState.Error).message)
            assertEquals(listOf("Server unavailable"), toasts)
            collectJob.cancel()
        }

    @Test
    fun `disable 2FA invalid token keeps Error state and does not transition to Done`() =
        runTest {
            accountInfoFlow.value = accountInfoFlow.value!!.copy(emailAuthFactor = true)
            coEvery {
                accountRepository.updateEmail(email = "alice@example.com", token = "BAD", emailAuthFactor = false)
            } returns AccountResult.Failure(AccountError.INVALID_TOKEN, "Expired")

            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.submitDisable2FA("BAD")
            advanceUntilIdle()

            val state = viewModel.uiState.value.twoFaFlow
            assertTrue("Expected EmailFlowState.Error, got $state", state is EmailFlowState.Error)
            assertEquals("Invalid or expired token", (state as EmailFlowState.Error).message)

            viewModel.dismiss2FADialog()
            assertEquals(EmailFlowState.Idle, viewModel.uiState.value.twoFaFlow)
        }

    @Test
    fun `disable 2FA success transitions to Done and emits confirmation toast`() =
        runTest {
            accountInfoFlow.value = accountInfoFlow.value!!.copy(emailAuthFactor = true)
            coEvery {
                accountRepository.updateEmail(email = "alice@example.com", token = "123456", emailAuthFactor = false)
            } returns AccountResult.Success(Unit)

            val viewModel = createViewModel()
            val toasts = mutableListOf<String>()
            val collectJob = launch { viewModel.toastEvents.collect { toasts.add(it) } }
            advanceUntilIdle()

            viewModel.submitDisable2FA(" 123456 ")
            advanceUntilIdle()

            assertEquals(EmailFlowState.Done, viewModel.uiState.value.twoFaFlow)
            assertEquals(listOf("Two-Factor Authentication disabled"), toasts)
            collectJob.cancel()
        }

    @Test
    fun `pwiOptOut reflects no-unauthenticated label and toggles cleanly with rollback on failure`() =
        runTest {
            val hiddenRecord =
                SelfProfileRecord(
                    cid = "cid-hidden",
                    record =
                        buildJsonObject {
                            put(
                                "labels",
                                buildJsonObject {
                                    put(
                                        "values",
                                        buildJsonArray {
                                            add(buildJsonObject { put("val", "!no-unauthenticated") })
                                        },
                                    )
                                },
                            )
                        },
                )
            coEvery { profileRepository.getSelfProfileRecord() } returns Result.success(hiddenRecord)
            coEvery { profileRepository.setLoggedOutVisibility("did:plc:alice", hidden = false) } returns Result.success(Unit)
            coEvery { profileRepository.setLoggedOutVisibility("did:plc:alice", hidden = true) } returns
                Result.failure(RuntimeException("network error"))

            val viewModel = createViewModel()
            val toasts = mutableListOf<String>()
            val collectJob = launch { viewModel.toastEvents.collect { toasts.add(it) } }
            advanceUntilIdle()

            assertTrue("Expected pwiOptOut=true when !no-unauthenticated label is present", viewModel.uiState.value.pwiOptOut)

            // Toggle OFF (make publicly visible)
            viewModel.togglePwiOptOut()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.pwiOptOut)
            assertFalse(viewModel.uiState.value.pwiPending)
            coVerify { profileRepository.setLoggedOutVisibility("did:plc:alice", hidden = false) }

            // Toggle ON fails -> reverts back to false and emits toast
            viewModel.togglePwiOptOut()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.pwiOptOut)
            assertFalse(viewModel.uiState.value.pwiPending)
            assertTrue(toasts.any { it == "We couldn't update your visibility setting right now. Please try again." })
            collectJob.cancel()
        }

    @Test
    fun `loadData checks biometric availability and refreshBiometricStatus updates it`() =
        runTest {
            every { biometricAuthManager.checkBiometricAvailability() } returns BiometricStatus.NotEnrolled

            val viewModel = createViewModel()
            advanceUntilIdle()

            assertEquals(BiometricStatus.NotEnrolled, viewModel.uiState.value.biometricStatus)

            every { biometricAuthManager.checkBiometricAvailability() } returns BiometricStatus.Available
            viewModel.refreshBiometricStatus()

            assertEquals(BiometricStatus.Available, viewModel.uiState.value.biometricStatus)
        }

    @Test
    fun `setAppLockEnabled persists to SettingsRepository and updates uiState`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isAppLockEnabled)

            viewModel.setAppLockEnabled(true)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isAppLockEnabled)
            verify { settingsRepository.isAppLockEnabled = true }

            viewModel.setAppLockEnabled(false)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isAppLockEnabled)
            verify { settingsRepository.isAppLockEnabled = false }
        }

    @Test
    fun `setAppLockTimeout persists timeout selection and updates uiState`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            assertEquals(AppLockTimeout.IMMEDIATELY, viewModel.uiState.value.appLockTimeout)

            viewModel.setAppLockTimeout(AppLockTimeout.FIVE_MINUTES)
            advanceUntilIdle()

            assertEquals(AppLockTimeout.FIVE_MINUTES, viewModel.uiState.value.appLockTimeout)
            verify { settingsRepository.appLockTimeout = AppLockTimeout.FIVE_MINUTES }
        }

    @Test
    fun `setLockScope switches scope and persists to SettingsRepository`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            assertEquals(LockScope.ENTIRE_APP, viewModel.uiState.value.lockScope)

            viewModel.setLockScope(LockScope.PRIVATE_CHATS_ONLY)
            advanceUntilIdle()

            assertEquals(LockScope.PRIVATE_CHATS_ONLY, viewModel.uiState.value.lockScope)
            verify { settingsRepository.lockScope = LockScope.PRIVATE_CHATS_ONLY }
        }

    @Test
    fun `setMlsChatLockEnabled persists MLS chat lock preference and updates uiState`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isMlsChatLockEnabled)

            viewModel.setMlsChatLockEnabled(true)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.isMlsChatLockEnabled)
            verify { settingsRepository.isMlsChatLockEnabled = true }
        }

    @Test
    fun `observing SettingsRepository lock flows updates PrivacySecurityUiState`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            appLockEnabledFlow.value = true
            appLockTimeoutFlow.value = AppLockTimeout.FIFTEEN_MINUTES
            lockScopeFlow.value = LockScope.PRIVATE_CHATS_ONLY
            mlsChatLockEnabledFlow.value = true
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.isAppLockEnabled)
            assertEquals(AppLockTimeout.FIFTEEN_MINUTES, state.appLockTimeout)
            assertEquals(LockScope.PRIVATE_CHATS_ONLY, state.lockScope)
            assertTrue(state.isMlsChatLockEnabled)
        }

    @Test
    fun `repeated loadData cancels prior app lock observer instead of leaking collectors`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()
            assertEquals(1, appLockEnabledFlow.subscriptionCount.value)

            viewModel.loadData()
            viewModel.loadData()
            advanceUntilIdle()

            assertEquals(1, appLockEnabledFlow.subscriptionCount.value)
        }
}
