package blue.catbird.feature.settings.account

import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountInfo
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthRepository.Companion.LOCAL_WIPE_INCOMPLETE_MESSAGE
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.LocalWipeOutcome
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DangerZoneViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val accountRepository = mockk<AccountRepository>(relaxed = true)
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val authState = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:alice"))

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { authRepository.authState } returns authState
        every { accountRepository.accountInfo } returns MutableStateFlow(
            AccountInfo("did:plc:alice", "alice.bsky.social", "alice@example.com", true, false)
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `delete with an incomplete local wipe finishes and does not report a clean wipe`() = runTest {
        coEvery { accountRepository.deleteAccount(any(), any(), any()) } returns AccountResult.Success(Unit)
        coEvery { authRepository.purgeLocalAccountData("did:plc:alice") } returns
            LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db"))

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        var done = false
        vm.confirmDelete(code = "123456", password = "password123", onDone = { done = true })
        advanceUntilIdle()

        assertTrue("The account is gone; the flow must still finish", done)
        assertEquals(LOCAL_WIPE_INCOMPLETE_MESSAGE, vm.uiState.value.error)
    }

    @Test
    fun `delete with a complete local wipe reports no warning`() = runTest {
        coEvery { accountRepository.deleteAccount(any(), any(), any()) } returns AccountResult.Success(Unit)
        coEvery { authRepository.purgeLocalAccountData("did:plc:alice") } returns LocalWipeOutcome.Complete

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        vm.confirmDelete(code = "123456", password = "password123", onDone = {})
        advanceUntilIdle()

        assertEquals(null, vm.uiState.value.error)
    }

    @Test
    fun `deactivate names the signed-in account and never the selected one`() = runTest {
        // The account details on screen, and the session store's selection, can belong to
        // another saved account. Only the published sign-in state says whose account this is.
        every { accountRepository.accountInfo } returns MutableStateFlow(
            AccountInfo("did:plc:bob", "bob.bsky.social", "bob@example.com", true, false)
        )
        coEvery { accountRepository.deactivateAccount("did:plc:alice") } returns AccountResult.Success(Unit)
        coEvery { authRepository.purgeLocalAccountData("did:plc:alice") } returns LocalWipeOutcome.Complete

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        var done = false
        vm.deactivate(onDone = { done = true })
        advanceUntilIdle()

        assertTrue(done)
        coVerifyOrder {
            accountRepository.deactivateAccount("did:plc:alice")
            authRepository.purgeLocalAccountData("did:plc:alice")
        }
        coVerify(exactly = 0) { accountRepository.deactivateAccount("did:plc:bob") }
        coVerify(exactly = 0) { authRepository.purgeLocalAccountData("did:plc:bob") }
        // The purge finishes the sign-out itself. A sign-out after it had nobody left to name
        // and tore down whichever saved account came next.
        coVerify(exactly = 0) { authRepository.logout() }
    }

    @Test
    fun `deactivate with nobody signed in sends nothing`() = runTest {
        authState.value = AuthState.Unauthenticated

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        var done = false
        vm.deactivate(onDone = { done = true })
        advanceUntilIdle()

        assertTrue(!done)
        assertNotNull(vm.uiState.value.error)
        assertTrue(!vm.uiState.value.deactivatePending)
        coVerify(exactly = 0) { accountRepository.deactivateAccount(any()) }
        coVerify(exactly = 0) { authRepository.purgeLocalAccountData(any()) }
    }

    @Test
    fun `sendDeleteCode advances deleteStep to VERIFY_CODE`() = runTest {
        coEvery { accountRepository.requestAccountDelete() } returns AccountResult.Success(Unit)

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        vm.sendDeleteCode()
        advanceUntilIdle()

        assertEquals(DeleteStep.VERIFY_CODE, vm.uiState.value.deleteStep)
    }

    @Test
    fun `confirmDelete failure returns to verify step and sets error`() = runTest {
        coEvery { accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE") } returns
            AccountResult.Failure(AccountError.INVALID_TOKEN, "Invalid token")

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        vm.sendDeleteCode()
        advanceUntilIdle()

        var done = false
        vm.confirmDelete("ABCDE", "password123", onDone = { done = true })
        advanceUntilIdle()

        assertTrue(!done)
        assertEquals(DeleteStep.VERIFY_CODE, vm.uiState.value.deleteStep)
        assertNotNull(vm.uiState.value.error)
        coVerify(exactly = 0) { authRepository.purgeLocalAccountData(any()) }
        coVerify(exactly = 0) { authRepository.logout() }
    }

    @Test
    fun `failed PDS deletion re-checks encrypted chat eligibility`() = runTest {
        // By this point the account's encrypted chat data has been erased, but the account
        // itself still exists and stays signed in.
        coEvery { accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE") } returns
            AccountResult.Failure(AccountError.INVALID_TOKEN, "Invalid token")

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        vm.confirmDelete("ABCDE", "password123", onDone = {})
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.refreshMLSEligibility("did:plc:alice") }
    }

    @Test
    fun `delete names the signed-in account, erases chat data before the PDS deletion, and does not sign out after the purge`() = runTest {
        every { accountRepository.accountInfo } returns MutableStateFlow(
            AccountInfo("did:plc:bob", "bob.bsky.social", "bob@example.com", true, false)
        )
        coEvery { accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE") } returns
            AccountResult.Success(Unit)
        coEvery { authRepository.purgeLocalAccountData("did:plc:alice") } returns LocalWipeOutcome.Complete

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        var done = false
        vm.confirmDelete("ABCDE", "password123", onDone = { done = true })
        advanceUntilIdle()

        assertTrue(done)
        coVerifyOrder {
            authRepository.deleteEncryptedChatDataBeforeAccountDeletion("did:plc:alice")
            accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE")
            authRepository.purgeLocalAccountData("did:plc:alice")
        }
        coVerify(exactly = 0) { authRepository.logout() }
        coVerify(exactly = 0) { authRepository.refreshMLSEligibility(any()) }
    }

    @Test
    fun `confirmDelete aborts PDS deletion when encrypted chat data wipe fails`() = runTest {
        coEvery {
            authRepository.deleteEncryptedChatDataBeforeAccountDeletion("did:plc:alice")
        } throws IllegalStateException("mls-ds unreachable")

        val vm = DangerZoneViewModel(accountRepository, authRepository)
        var done = false
        vm.confirmDelete("ABCDE", "password123", onDone = { done = true })
        advanceUntilIdle()

        assertTrue(!done)
        assertTrue(vm.uiState.value.error.orEmpty().contains("encrypted chat data"))
        coVerify(exactly = 0) { accountRepository.deleteAccount(any(), any(), any()) }
    }
}
