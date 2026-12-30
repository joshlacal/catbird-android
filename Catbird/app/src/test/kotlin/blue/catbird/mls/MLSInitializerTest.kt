package blue.catbird.mls

import android.content.Context
import androidx.lifecycle.LifecycleOwner
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MLSInitializerTest {
    private lateinit var authStateFlow: MutableStateFlow<AuthState>
    private lateinit var authRepository: AuthRepository
    private lateinit var sdkManager: MlsSdkManager
    private lateinit var appContext: Context
    private lateinit var lifecycleOwner: LifecycleOwner
    private lateinit var testDispatcher: TestDispatcher
    private lateinit var initializer: MLSInitializer

    @Before
    fun setUp() {
        authStateFlow = MutableStateFlow(AuthState.Loading)
        authRepository = mockk(relaxed = true)
        sdkManager = mockk(relaxed = true)
        appContext = mockk(relaxed = true)
        lifecycleOwner = mockk(relaxed = true)
        testDispatcher = StandardTestDispatcher()

        every { authRepository.authState } returns authStateFlow
        coEvery { authRepository.refreshMLSEligibility(any()) } just runs
        every { sdkManager.isMlsChatEnabled() } returns true
        every { sdkManager.currentDidOrNull() } returns null

        initializer =
            MLSInitializer(
                authRepository = authRepository,
                sdkManager = sdkManager,
                appContext = appContext,
                ioDispatcher = testDispatcher,
            )
    }

    @Test
    fun `onStop executes prepareForBackground after cancelling foreground scope`() {
        initializer.onStart(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { sdkManager.ensurePreCutoverWipeOnce() }
        verify(exactly = 1) { sdkManager.resumeFromBackground() }

        initializer.onStop(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { sdkManager.prepareForBackground() }
    }

    @Test
    fun `onStop cancels authState collection so background emissions are ignored`() {
        initializer.onStart(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        authStateFlow.value = AuthState.Authenticated(did = "did:plc:alice")
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 1) { authRepository.refreshMLSEligibility("did:plc:alice") }

        initializer.onStop(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        authStateFlow.value = AuthState.Authenticated(did = "did:plc:bob")
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { authRepository.refreshMLSEligibility("did:plc:bob") }
    }

    @Test
    fun `rapid onStart followed by onStop skips resumeFromBackground and runs prepareForBackground`() {
        val events = mutableListOf<String>()
        every { sdkManager.ensurePreCutoverWipeOnce() } answers { events.add("wipe") }
        every { sdkManager.resumeFromBackground() } answers { events.add("resumeFromBackground") }
        every { sdkManager.prepareForBackground() } answers { events.add("prepareForBackground") }

        initializer.onStart(lifecycleOwner)
        initializer.onStop(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("wipe", "prepareForBackground"), events)
    }

    @Test
    fun `rapid onStop followed by onStart serializes transitions in lifecycle order`() {
        val events = mutableListOf<String>()
        every { sdkManager.ensurePreCutoverWipeOnce() } answers { events.add("wipe") }
        every { sdkManager.resumeFromBackground() } answers { events.add("resumeFromBackground") }
        every { sdkManager.prepareForBackground() } answers { events.add("prepareForBackground") }

        initializer.onStart(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("wipe", "resumeFromBackground"), events)

        events.clear()
        initializer.onStop(lifecycleOwner)
        initializer.onStart(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("prepareForBackground", "wipe", "resumeFromBackground"), events)
    }

    @Test
    fun `duplicate onStart and onStop callbacks are idempotent`() {
        initializer.onStart(lifecycleOwner)
        initializer.onStart(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { sdkManager.ensurePreCutoverWipeOnce() }
        verify(exactly = 1) { sdkManager.resumeFromBackground() }

        initializer.onStop(lifecycleOwner)
        initializer.onStop(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { sdkManager.prepareForBackground() }
    }

    @Test
    fun `onStart skips resumeFromBackground when MLS chat is disabled`() {
        every { sdkManager.isMlsChatEnabled() } returns false

        initializer.onStart(lifecycleOwner)
        testDispatcher.scheduler.advanceUntilIdle()

        verify(exactly = 1) { sdkManager.ensurePreCutoverWipeOnce() }
        verify(exactly = 0) { sdkManager.resumeFromBackground() }
    }
}
