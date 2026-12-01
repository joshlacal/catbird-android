package blue.catbird.feature.settings

import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.LocalWipeOutcome
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.FeatureFlags
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsHomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `signOutAll signs out every saved account by name`() = runTest(testDispatcher) {
        val accountManager = mockk<AccountManager>(relaxed = true)
        every { accountManager.accounts } returns MutableStateFlow(
            listOf(Account("did:plc:a"), Account("did:plc:b"), Account("did:plc:c")),
        )
        every { accountManager.currentDid } returns MutableStateFlow<String?>("did:plc:a")
        val authRepository = mockk<AuthRepository>(relaxed = true)
        coEvery { authRepository.logoutAccount(any()) } returns LocalWipeOutcome.Complete
        coEvery { authRepository.logout() } returns LocalWipeOutcome.Complete
        val profileRepository = mockk<ProfileRepository>()
        coEvery { profileRepository.getProfile(any()) } returns Result.failure(IllegalStateException("offline"))
        val viewModel = SettingsHomeViewModel(
            accountManager = accountManager,
            profileRepository = profileRepository,
            authRepository = authRepository,
            featureFlags = mockk<FeatureFlags>(relaxed = true),
        )

        var done = false
        viewModel.signOutAll { done = true }
        advanceUntilIdle()

        assertTrue(done)
        coVerifyOrder {
            authRepository.logoutAccount("did:plc:a")
            authRepository.logoutAccount("did:plc:b")
            authRepository.logoutAccount("did:plc:c")
            authRepository.logout()
        }
        // Moving the selection never chose which account a sign-out acts on; it only looked
        // as if it did, and left every account after the first signed in at the gateway.
        coVerify(exactly = 0) { accountManager.setCurrent(any()) }
        coVerify(exactly = 0) { authRepository.logoutCurrentAccount() }
    }
}
