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
    fun `binds device only after authoritative bridge sync`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID, any()) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.bind(USER_DID) } returns
            DeviceAuthBindingStatus(DEVICE_ID, 1, "2026-07-13T12:00:00Z")
        val subject = MLSDeviceManager(client, binding)

        val result = subject.ensureDeviceRegistered(USER_DID, 1L)

        assertEquals(USER_DID, result)
        coVerifyOrder {
            bridge.sync(true)
            binding.bind(USER_DID)
        }
    }

    @Test
    fun `typed ServerException 429 maps to DeviceLimitReachedException`() = runTest {
        val client = mockk<MLSClient>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID, any()) } throws OrchestratorBridgeException.ServerException(429u, "device limit exceeded")
        val subject = MLSDeviceManager(client, binding)

        org.junit.Assert.assertThrows(DeviceLimitReachedException::class.java) {
            kotlinx.coroutines.runBlocking {
                subject.ensureDeviceRegistered(USER_DID, 1L)
            }
        }
    }

    @Test
    fun `wording-only 429 message does not map to DeviceLimitReachedException`() = runTest {
        val client = mockk<MLSClient>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID, any()) } throws RuntimeException("Error 429: device limit reached in network layer")
        val subject = MLSDeviceManager(client, binding)

        val thrown = org.junit.Assert.assertThrows(RuntimeException::class.java) {
            kotlinx.coroutines.runBlocking {
                subject.ensureDeviceRegistered(USER_DID, 1L)
            }
        }
        org.junit.Assert.assertFalse("Wording-only exception must not be mapped to DeviceLimitReachedException", thrown is DeviceLimitReachedException)
    }

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
    }
}
