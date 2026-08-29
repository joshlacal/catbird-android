package blue.catbird.feature.settings.account

import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountInfo
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AccountManager
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.ComAtprotoServerDescribeServerOutput
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeHandleViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val accountRepository = mockk<AccountRepository>(relaxed = true)
    private val accountManager = mockk<AccountManager>(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { accountManager.currentDid } returns MutableStateFlow("did:plc:alice")
        every { accountRepository.accountInfo } returns MutableStateFlow(
            AccountInfo("did:plc:alice", "alice.bsky.social", "alice@example.com", true, false)
        )
        coEvery { accountRepository.describeServer() } returns AccountResult.Success(
            ComAtprotoServerDescribeServerOutput(
                availableUserDomains = listOf(".bsky.social"),
                did = DID.parse("did:plc:pds"),
            )
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `saveProvidedHandle success updates handle and session`() = runTest {
        coEvery { accountRepository.updateHandle("newalice.bsky.social") } returns AccountResult.Success(Unit)

        val vm = ChangeHandleViewModel(accountRepository, accountManager)
        advanceUntilIdle()

        vm.onSubdomainChanged("newalice")
        vm.saveProvidedHandle()
        advanceUntilIdle()

        coVerify(exactly = 1) { accountRepository.updateHandle("newalice.bsky.social") }
        assertTrue(vm.uiState.value.success)
    }

    @Test
    fun `saveProvidedHandle maps handle taken error`() = runTest {
        coEvery { accountRepository.updateHandle("taken.bsky.social") } returns AccountResult.Failure(AccountError.HANDLE_TAKEN)

        val vm = ChangeHandleViewModel(accountRepository, accountManager)
        advanceUntilIdle()

        vm.onSubdomainChanged("taken")
        vm.saveProvidedHandle()
        advanceUntilIdle()

        assertEquals("Handle already taken.", vm.uiState.value.error)
        assertFalse(vm.uiState.value.success)
    }

    @Test
    fun `verifyDomain didMismatch blocks save`() = runTest {
        coEvery { accountRepository.resolveHandleToDid("other.com") } returns AccountResult.Success("did:plc:other")

        val vm = ChangeHandleViewModel(accountRepository, accountManager)
        advanceUntilIdle()

        vm.onDomainChanged("other.com")
        vm.verifyDomain()
        advanceUntilIdle()

        assertEquals("did:plc:other", vm.uiState.value.didMismatch)
        assertFalse(vm.uiState.value.domainVerified)

        vm.saveOwnDomainHandle()
        advanceUntilIdle()

        coVerify(exactly = 0) { accountRepository.updateHandle(any()) }
    }

    @Test
    fun `verifyDomain matching did enables saveOwnDomainHandle`() = runTest {
        coEvery { accountRepository.resolveHandleToDid("alice.com") } returns AccountResult.Success("did:plc:alice")
        coEvery { accountRepository.updateHandle("alice.com") } returns AccountResult.Success(Unit)

        val vm = ChangeHandleViewModel(accountRepository, accountManager)
        advanceUntilIdle()

        vm.onDomainChanged("alice.com")
        vm.verifyDomain()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.domainVerified)

        vm.saveOwnDomainHandle()
        advanceUntilIdle()

        coVerify(exactly = 1) { accountRepository.updateHandle("alice.com") }
        assertTrue(vm.uiState.value.success)
    }
}
