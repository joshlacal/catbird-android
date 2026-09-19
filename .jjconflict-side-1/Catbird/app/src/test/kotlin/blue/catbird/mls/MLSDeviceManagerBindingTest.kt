package blue.catbird.mls

import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MLSDeviceManagerBindingTest {
    @Test
    fun `establishes canonical native enrollment authority before sync publishes packages`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.bind(USER_DID) } returns
            DeviceAuthBindingStatus(DEVICE_ID, 1, "2026-07-13T12:00:00Z")
        val subject = MLSDeviceManager(client, binding)

        val result = subject.ensureDeviceRegistered(USER_DID)

        assertEquals(USER_DID, result)
        coVerifyOrder {
            binding.bind(USER_DID)
            bridge.sync(true)
        }
    }

    @Test fun `failed canonical enrollment cannot start synchronization mutations`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>(relaxed = true)
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID) } returns bridge
        coEvery { binding.bind(USER_DID) } throws IllegalStateException("Native/server key mismatch")
        val result = runCatching { MLSDeviceManager(client, binding).ensureDeviceRegistered(USER_DID) }
        org.junit.Assert.assertTrue(result.isFailure)
        io.mockk.verify(exactly = 0) { bridge.sync(any()) }
    }

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
    }
}
