package blue.catbird.feature.settings.account

import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountInfo
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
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
    private val accountManager = mockk<AccountManager>(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { accountManager.currentDid } returns MutableStateFlow("did:plc:alice")
        every { accountRepository.accountInfo } returns MutableStateFlow(
            AccountInfo("did:plc:alice", "alice.bsky.social", "alice@example.com", true, false)
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `delete with an incomplete local wipe signs out and does not report a clean wipe`() = runTest {
        coEvery { accountRepository.deleteAccount(any(), any(), any()) } returns AccountResult.Success(Unit)
        coEvery { authRepository.purgeLocalAccountData("did:plc:alice") } returns
            LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db"))
        coEvery { authRepository.logout() } returns LocalWipeOutcome.Complete

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        var done = false
        vm.confirmDelete(code = "123456", password = "password123", onDone = { done = true })
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.logout() }
        assertTrue("The account is gone; the flow must still finish", done)
        assertEquals(LOCAL_WIPE_INCOMPLETE_MESSAGE, vm.uiState.value.error)
    }

    @Test
    fun `delete with a complete local wipe reports no warning`() = runTest {
        coEvery { accountRepository.deleteAccount(any(), any(), any()) } returns AccountResult.Success(Unit)
        coEvery { authRepository.purgeLocalAccountData("did:plc:alice") } returns LocalWipeOutcome.Complete
        coEvery { authRepository.logout() } returns LocalWipeOutcome.Complete

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        vm.confirmDelete(code = "123456", password = "password123", onDone = {})
        advanceUntilIdle()

        assertEquals(null, vm.uiState.value.error)
    }

    @Test
    fun `deactivate success purges local data and logs out`() = runTest {
        coEvery { accountRepository.deactivateAccount() } returns AccountResult.Success(Unit)

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        var done = false
        vm.deactivate(onDone = { done = true })
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.purgeLocalAccountData("did:plc:alice") }
        coVerify(exactly = 1) { authRepository.logout() }
        assertTrue(done)
    }

    @Test
    fun `sendDeleteCode advances deleteStep to VERIFY_CODE`() = runTest {
        coEvery { accountRepository.requestAccountDelete() } returns AccountResult.Success(Unit)

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        vm.sendDeleteCode()
        advanceUntilIdle()

        assertEquals(DeleteStep.VERIFY_CODE, vm.uiState.value.deleteStep)
    }

    @Test
    fun `confirmDelete failure returns to verify step and sets error`() = runTest {
        coEvery { accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE") } returns
            AccountResult.Failure(AccountError.INVALID_TOKEN, "Invalid token")

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        vm.sendDeleteCode()
        advanceUntilIdle()

        var done = false
        vm.confirmDelete("ABCDE", "password123", onDone = { done = true })
        advanceUntilIdle()

        assertEquals(DeleteStep.VERIFY_CODE, vm.uiState.value.deleteStep)
        assertNotNull(vm.uiState.value.error)
        coVerify(exactly = 0) { authRepository.logout() }
    }

    @Test
    fun `confirmDelete erases encrypted MLS chat data strictly before PDS deleteAccount`() = runTest {
        coEvery { accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE") } returns
            AccountResult.Success(Unit)

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        var done = false
        vm.confirmDelete("ABCDE", "password123", onDone = { done = true })
        advanceUntilIdle()

        assertTrue(done)
        coVerifyOrder {
            authRepository.deleteEncryptedChatDataBeforeAccountDeletion("did:plc:alice")
            accountRepository.deleteAccount("did:plc:alice", "password123", "ABCDE")
            authRepository.purgeLocalAccountData("did:plc:alice")
            authRepository.logout()
        }
    }

    @Test
    fun `confirmDelete aborts PDS deletion when encrypted chat data wipe fails`() = runTest {
        coEvery {
            authRepository.deleteEncryptedChatDataBeforeAccountDeletion("did:plc:alice")
        } throws IllegalStateException("mls-ds unreachable")

        val vm = DangerZoneViewModel(accountRepository, authRepository, accountManager)
        var done = false
        vm.confirmDelete("ABCDE", "password123", onDone = { done = true })
        advanceUntilIdle()

        assertTrue(!done)
        assertTrue(vm.uiState.value.error.orEmpty().contains("encrypted chat data"))
        coVerify(exactly = 0) { accountRepository.deleteAccount(any(), any(), any()) }
    }
}
