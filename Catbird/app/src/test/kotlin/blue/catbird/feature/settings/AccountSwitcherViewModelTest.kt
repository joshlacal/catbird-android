package blue.catbird.feature.settings

import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.util.MainDispatcherRule
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountSwitcherViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val accounts = MutableStateFlow(listOf(Account("did:plc:alice"), Account("did:plc:bob")))
    private val currentDid = MutableStateFlow<String?>("did:plc:alice")
    private val accountManager =
        mockk<AccountManager>(relaxed = true).also {
            every { it.accounts } returns accounts
            every { it.currentDid } returns currentDid
        }

    @Test
    fun `switch shows loading, then an error with retry, and does not dismiss on failure`() =
        runTest(mainDispatcherRule.testDispatcher) {
            var gate = CompletableDeferred<Result<Unit>>()
            val attempts = mutableListOf<String>()
            val vm =
                AccountSwitcherViewModel(accountManager) { did ->
                    attempts += did
                    gate.await()
                }
            backgroundScope.launch { vm.uiState.collect {} }
            var dismissed = 0

            vm.switchAccount("did:plc:bob") { dismissed++ }
            runCurrent()
            assertEquals("did:plc:bob", vm.uiState.value.switchingDid)
            assertTrue(vm.uiState.value.isSwitching)

            // A second tap while switching is ignored.
            vm.switchAccount("did:plc:alice") { dismissed++ }
            assertEquals(listOf("did:plc:bob"), attempts)

            gate.complete(Result.failure(IllegalStateException("gateway timeout did:plc:bob")))
            runCurrent()
            val failed = vm.uiState.value
            assertFalse(failed.isSwitching)
            assertEquals(AccountSwitcherViewModel.SWITCH_FAILED_MESSAGE, failed.errorMessage)
            assertFalse("Error copy must not leak DIDs or exception text", failed.errorMessage!!.contains("did:"))
            assertEquals("did:plc:bob", failed.failedDid)
            assertEquals("Sheet must stay open on failure", 0, dismissed)

            gate = CompletableDeferred()
            vm.retry { dismissed++ }
            runCurrent()
            assertEquals("did:plc:bob", vm.uiState.value.switchingDid)
            assertNull("Retry clears the old error", vm.uiState.value.errorMessage)

            gate.complete(Result.success(Unit))
            runCurrent()
            assertEquals(1, dismissed)
            assertFalse(vm.uiState.value.isSwitching)
            assertNull(vm.uiState.value.errorMessage)
            assertEquals(listOf("did:plc:bob", "did:plc:bob"), attempts)
        }

    @Test
    fun `a thrown exception is reported as a failure, not a crash`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val vm = AccountSwitcherViewModel(accountManager) { throw IllegalStateException("boom") }
            backgroundScope.launch { vm.uiState.collect {} }
            var dismissed = false

            vm.switchAccount("did:plc:bob") { dismissed = true }
            runCurrent()

            assertFalse(dismissed)
            assertEquals(AccountSwitcherViewModel.SWITCH_FAILED_MESSAGE, vm.uiState.value.errorMessage)
        }

    @Test
    fun `keeps active display name, reuses local names, and performs no remote lookup for inactive accounts`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val authRepository = mockk<AuthRepository>(relaxed = true)
            val vm =
                AccountSwitcherViewModel(
                    accountManager = accountManager,
                    authRepository = authRepository,
                )
            backgroundScope.launch { vm.uiState.collect {} }

            // Settings entry supplies the active profile's display name only.
            vm.rememberDisplayNames(mapOf("did:plc:alice" to "  Alice Lin  ", "did:plc:blank" to "   "))
            runCurrent()

            assertEquals(mapOf("did:plc:alice" to "Alice Lin"), vm.uiState.value.displayNames)
            assertNull("Inactive account should not be remotely hydrated", vm.uiState.value.displayNames["did:plc:bob"])

            // Opening from MainActivity / session-expired entry supplies no names, reuses local names,
            // and still triggers no remote lookups or auth calls.
            vm.rememberDisplayNames(emptyMap())
            runCurrent()

            assertEquals(mapOf("did:plc:alice" to "Alice Lin"), vm.uiState.value.displayNames)
            assertNull(vm.uiState.value.displayNames["did:plc:bob"])
            verify { authRepository wasNot Called }
        }
}
