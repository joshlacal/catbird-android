package blue.catbird.feature.settings.account

import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountInfo
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChangePasswordViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val accountRepository = mockk<AccountRepository>(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { accountRepository.accountInfo } returns MutableStateFlow(
            AccountInfo(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                email = "alice@example.com",
                emailConfirmed = true,
                emailAuthFactor = false,
            )
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `formatResetCode formats 10 alphanumerics`() {
        assertEquals("ABCDE-FGHIJ", formatResetCode("abcdefghij"))
        assertEquals("ABCDE-FGHIJ", formatResetCode("ABCDE-FGHIJ"))
        assertEquals("ABCDE-FGHIJ", formatResetCode("abcde fghij"))
        assertNull(formatResetCode("too-short"))
    }

    @Test
    fun `changePassword rejects malformed code without network call`() = runTest {
        val vm = ChangePasswordViewModel(accountRepository)
        vm.changePassword("short", "newpassword123")

        assertEquals("You have entered an invalid code. It should look like XXXXX-XXXXX.", vm.uiState.value.error)
        coVerify(exactly = 0) { accountRepository.resetPassword(any(), any()) }
    }

    @Test
    fun `changePassword rejects short password without network call`() = runTest {
        val vm = ChangePasswordViewModel(accountRepository)
        vm.changePassword("ABCDE-FGHIJ", "short")

        assertEquals("Password must be at least 8 characters long.", vm.uiState.value.error)
        coVerify(exactly = 0) { accountRepository.resetPassword(any(), any()) }
    }

    @Test
    fun `changePassword success advances stage to DONE`() = runTest {
        coEvery { accountRepository.resetPassword("ABCDE-FGHIJ", "validPassword123") } returns AccountResult.Success(Unit)

        val vm = ChangePasswordViewModel(accountRepository)
        vm.changePassword("ABCDE-FGHIJ", "validPassword123")
        advanceUntilIdle()

        assertEquals(ChangePasswordStage.DONE, vm.uiState.value.stage)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `changePassword invalid token maps to friendly error`() = runTest {
        coEvery { accountRepository.resetPassword("ABCDE-FGHIJ", "validPassword123") } returns AccountResult.Failure(AccountError.INVALID_TOKEN)

        val vm = ChangePasswordViewModel(accountRepository)
        vm.changePassword("ABCDE-FGHIJ", "validPassword123")
        advanceUntilIdle()

        assertEquals("This confirmation code is not valid.", vm.uiState.value.error)
    }
}
