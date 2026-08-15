package blue.catbird.feature.settings

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.network.NetworkService
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountSettingsViewModelTest {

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
    fun `state exposes handle and did from the gateway session`() = runTest {
        val authRepository = mockk<AuthRepository>(relaxed = true)
        val sessionManager = mockk<SessionManager>(relaxed = true)
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)
        val networkService = mockk<NetworkService>(relaxed = true)

        val mockGatewaySession = GatewaySessionData(
            did = "did:plc:alice",
            gatewaySessionId = "session-123",
            handle = "alice.catbird.blue"
        )
        every { sessionManager.getGatewaySession() } returns mockGatewaySession
        every { sessionManager.getSession() } returns null
        every { atProtoClient.getDid() } returns "did:plc:alice"
        every { networkService.getBaseUrl() } returns "https://api.catbird.blue"
        every { atProtoClient.networkService } returns networkService

        val viewModel = AccountSettingsViewModel(
            authRepository = authRepository,
            sessionManager = sessionManager,
            atProtoClient = atProtoClient
        )

        assertEquals("alice.catbird.blue", viewModel.uiState.value.handle)
        assertEquals("did:plc:alice", viewModel.uiState.value.did)
        assertEquals("api.catbird.blue", viewModel.uiState.value.serviceHost)
    }

    @Test
    fun `sign-out calls the AuthRepository logout function`() = runTest {
        val authRepository = mockk<AuthRepository>(relaxed = true)
        val sessionManager = mockk<SessionManager>(relaxed = true)
        val atProtoClient = mockk<ATProtoClient>(relaxed = true)
        val networkService = mockk<NetworkService>(relaxed = true)
        every { atProtoClient.networkService } returns networkService
        every { networkService.getBaseUrl() } returns "https://bsky.social"

        val viewModel = AccountSettingsViewModel(
            authRepository = authRepository,
            sessionManager = sessionManager,
            atProtoClient = atProtoClient
        )

        var onSignedOutCalled = false
        viewModel.logout(onSuccess = { onSignedOutCalled = true })

        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.logout() }
        assertTrue(onSignedOutCalled)
    }
}
