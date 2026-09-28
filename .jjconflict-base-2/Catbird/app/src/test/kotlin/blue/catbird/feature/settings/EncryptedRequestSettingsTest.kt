package blue.catbird.feature.settings

import blue.catbird.data.repository.*
import blue.catbird.mls.DirectRequestRepository
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EncryptedRequestSettingsTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun `delivery choice stays unconfirmed until exact native acknowledgement`() = runTest {
        val settings = mockk<ChatSettingsRepository> {
            coEvery { getDeclaration() } returns Result.success(AllowIncoming.FOLLOWING)
            coEvery { getNotificationPrefs() } returns Result.success(ChatNotificationPrefs(true, true, true, true))
        }
        val requests = mockk<DirectRequestRepository> {
            every { owner() } returns "did:plc:alice"
            every { observeOwner() } returns flowOf("did:plc:alice")
            coEvery { deliveryEnabled("did:plc:alice") } returns null
            coEvery { setDeliveryEnabled(true, "did:plc:alice") } throws IllegalStateException("Timeout after server write")
        }
        val vm = ChatSettingsViewModel(settings, requests)
        advanceUntilIdle()
        assertNull(vm.uiState.value.encryptedRequestDelivery)
        vm.setEncryptedRequestDelivery(true)
        vm.setEncryptedRequestDelivery(false)
        advanceUntilIdle()
        assertNull(vm.uiState.value.encryptedRequestDelivery)
        assertNotNull(vm.uiState.value.encryptedRequestError)
        coVerify(exactly = 1) { requests.setDeliveryEnabled(true, "did:plc:alice") }
        coVerify(exactly = 0) { requests.setDeliveryEnabled(false, "did:plc:alice") }
        coEvery { requests.setDeliveryEnabled(true, "did:plc:alice") } returns Unit
        vm.setEncryptedRequestDelivery(true)
        advanceUntilIdle()
        assertEquals(true, vm.uiState.value.encryptedRequestDelivery)
    }
}
