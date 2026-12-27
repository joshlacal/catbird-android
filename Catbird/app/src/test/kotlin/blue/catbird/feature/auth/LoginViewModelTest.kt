package blue.catbird.feature.auth

import android.content.Context
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.LocalWipeOutcome
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.DatabaseProvider
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.gatewayHandleCallback
import blue.catbird.petrel.client.gatewayStartOAuthFlow
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
class LoginViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val notice = MutableStateFlow<LocalWipeOutcome.Incomplete?>(null)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { authRepository.authState } returns MutableStateFlow<AuthState>(AuthState.Unauthenticated)
        every { authRepository.incompleteWipeNotice } returns notice
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `an incomplete wipe shows on the sign-in screen until it is cleared`() =
        runTest(testDispatcher) {
            val vm = LoginViewModel(authRepository)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.localWipeIncomplete)

            notice.value = LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db"))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.localWipeIncomplete)

            notice.value = null
            advanceUntilIdle()
            assertFalse(vm.uiState.value.localWipeIncomplete)
        }

    @Test
    fun `dismissing the notice acknowledges it`() =
        runTest(testDispatcher) {
            val vm = LoginViewModel(authRepository)

            vm.dismissLocalWipeNotice()

            verify(exactly = 1) { authRepository.acknowledgeIncompleteWipe() }
        }

    @Test
    fun `sign-in screen shows an incomplete wipe that happened before it opened`() =
        runTest(testDispatcher) {
            notice.value = LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db"))

            val vm = LoginViewModel(authRepository)

            assertTrue(vm.uiState.value.localWipeIncomplete)
        }

    @Test
    fun `add-account modal does not auto-dismiss for already active session and preserves session on cancel`() =
        runTest(testDispatcher) {
            val activeFlow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:existing"))
            every { authRepository.authState } returns activeFlow
            coEvery { authRepository.beginAddAccountGatewayLogin("bob.bsky.social") } returns "https://nest.catbird.blue/oauth/start"

            val vm = LoginViewModel(authRepository, isAddingAccount = true)
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isAddingAccount)
            assertFalse("Existing active session must not dismiss add-account modal", vm.uiState.value.isAuthenticated)

            vm.login("bob.bsky.social")
            advanceUntilIdle()

            assertEquals("https://nest.catbird.blue/oauth/start", vm.uiState.value.authUrl)
            assertFalse("Opening browser tab must not mark modal completed", vm.uiState.value.isAuthenticated)
            coVerify(exactly = 1) { authRepository.beginAddAccountGatewayLogin("bob.bsky.social") }
            coVerify(exactly = 0) { authRepository.login(any(), any()) }

            // Completing OAuth for second account transitions modal to authenticated
            activeFlow.value = AuthState.Loading
            advanceUntilIdle()
            activeFlow.value = AuthState.Authenticated("did:plc:bob")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isAuthenticated)
        }

    @Test
    fun `gateway sign-up validates custom HTTPS PDS and supports featured providers`() =
        runTest(testDispatcher) {
            coEvery { authRepository.beginGatewaySignUp(any(), any()) } returns "https://nest.catbird.blue/oauth/signup"

            val vm = LoginViewModel(authRepository, isAddingAccount = false)
            vm.setMode(LoginMode.CREATE_ACCOUNT)
            vm.selectProvider(AccountProvider.Blacksky)
            vm.signUp()
            advanceUntilIdle()
            coVerify(exactly = 1) { authRepository.beginGatewaySignUp("https://blacksky.app", false) }

            // Non-HTTPS custom PDS is rejected locally with inline error and zero network calls
            vm.selectProvider(AccountProvider.Custom)
            vm.updateCustomPdsUrl("http://insecure.example.com")
            vm.signUp()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.customPdsError)
            coVerify(exactly = 0) { authRepository.beginGatewaySignUp("http://insecure.example.com", any()) }

            // Valid HTTPS custom PDS passes cleanly
            vm.updateCustomPdsUrl("https://pds.example.com/")
            assertNull(vm.uiState.value.customPdsError)
            vm.signUp()
            advanceUntilIdle()
            coVerify(exactly = 1) { authRepository.beginGatewaySignUp("https://pds.example.com", false) }
        }

    @Test
    fun `failed add-account callback followed by cancel restores existing authenticated session`() =
        runTest(testDispatcher) {
            val existingDid = "did:plc:existing"
            val context = mockk<Context>(relaxed = true)
            val atProtoClient = mockk<ATProtoClient>(relaxed = true)
            val sessionManager = mockk<SessionManager>(relaxed = true)
            val databaseProvider = mockk<DatabaseProvider>(relaxed = true)
            val gatewaySessionStore = mockk<AndroidGatewaySessionStore>(relaxed = true)
            val accountManager = mockk<AccountManager>(relaxed = true)

            every { sessionManager.getSession() } returns
                SessionData(
                    did = existingDid,
                    gatewaySessionId = "gw-session-existing",
                    email = null,
                    handle = "alice.bsky.social",
                )

            mockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
            try {
                coEvery { atProtoClient.gatewayStartOAuthFlow(any()) } returns "https://api.catbird.blue/auth/login"
                coEvery { atProtoClient.gatewayHandleCallback(any()) } throws IllegalStateException("OAuth state mismatch")

                val realRepo =
                    AuthRepository(
                        context = context,
                        atProtoClient = atProtoClient,
                        sessionManager = sessionManager,
                        databaseProvider = databaseProvider,
                        gatewaySessionStore = gatewaySessionStore,
                        accountManager = accountManager,
                    )

                // Seed repository into Authenticated(existingDid) as if Account A is signed in
                val authStateField =
                    AuthRepository::class.java.getDeclaredField("_authState").apply {
                        isAccessible = true
                    }

                @Suppress("UNCHECKED_CAST")
                val mutableAuthState = authStateField.get(realRepo) as MutableStateFlow<AuthState>
                mutableAuthState.value = AuthState.Authenticated(existingDid)

                val vm = LoginViewModel(realRepo, isAddingAccount = true)
                advanceUntilIdle()
                assertFalse(vm.uiState.value.isAuthenticated)

                // Start an add-account flow so the callback is recognized as pending (L35),
                // then simulate a failed callback putting AuthRepository into AuthenticationFailed.
                realRepo.beginAddAccountGatewayLogin("bob.bsky.social")
                realRepo.completeGatewayLogin("catbird://oauth/callback?code=bad")
                advanceUntilIdle()
                assertTrue(realRepo.authState.value is AuthState.AuthenticationFailed)
                assertEquals("OAuth state mismatch", vm.uiState.value.error)

                // Canceling the add-account modal restores Authenticated(existingDid)
                vm.onCancelAddAccount()
                assertEquals(AuthState.Authenticated(existingDid), realRepo.authState.value)

                // Guard: refusing restore when persisted session no longer matches expectedDid
                mutableAuthState.value = AuthState.AuthenticationFailed("failed")
                every { sessionManager.getSession() } returns null
                assertFalse(realRepo.restoreActiveSessionAfterCancelledAddAccount(existingDid))
                assertTrue(realRepo.authState.value is AuthState.AuthenticationFailed)
            } finally {
                unmockkStatic("blue.catbird.petrel.client.ATProtoClientGatewayExtKt")
            }
        }

    @Test
    fun `login rethrows CancellationException without surfacing an error`() =
        runTest(testDispatcher) {
            val activeFlow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:existing"))
            every { authRepository.authState } returns activeFlow
            coEvery { authRepository.beginAddAccountGatewayLogin(any()) } throws CancellationException("cancelled")

            val vm = LoginViewModel(authRepository, isAddingAccount = true)
            vm.login("bob.bsky.social")
            advanceUntilIdle()

            assertNull(vm.uiState.value.error)
        }
}
