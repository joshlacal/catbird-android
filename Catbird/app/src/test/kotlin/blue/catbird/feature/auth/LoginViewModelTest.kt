package blue.catbird.feature.auth

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.LocalWipeOutcome
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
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
    fun `an incomplete wipe shows on the sign-in screen until it is cleared`() = runTest(testDispatcher) {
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
    fun `dismissing the notice acknowledges it`() = runTest(testDispatcher) {
        val vm = LoginViewModel(authRepository)

        vm.dismissLocalWipeNotice()

        verify(exactly = 1) { authRepository.acknowledgeIncompleteWipe() }
    }

    @Test
    fun `sign-in screen shows an incomplete wipe that happened before it opened`() = runTest(testDispatcher) {
        notice.value = LocalWipeOutcome.Incomplete(listOf("/data/catbird-mls/alice.db"))

        val vm = LoginViewModel(authRepository)

        assertTrue(vm.uiState.value.localWipeIncomplete)
    }
}
