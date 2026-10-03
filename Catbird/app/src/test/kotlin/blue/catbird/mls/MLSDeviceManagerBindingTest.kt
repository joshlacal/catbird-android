package blue.catbird.mls

import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MLSDeviceManagerBindingTest {
    @Test
    fun `evaluates device readiness only after authoritative bridge sync`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID) } returns
            DeviceReadinessResult.Ready(DEVICE_ID, 1L, SIGNING_KEY)
        val subject = MLSDeviceManager(client, binding)

        val result = subject.ensureDeviceRegistered(USER_DID)

        assertEquals(USER_DID, result)
        coVerifyOrder {
            bridge.sync(true)
            binding.evaluateDeviceReadiness(USER_DID)
        }
    }

    @Test
    fun `ensureDeviceRegistered succeeds when readiness returns auto enrolled`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID) } returns
            DeviceReadinessResult.Enrolled(DEVICE_ID, 1L, SIGNING_KEY)
        val subject = MLSDeviceManager(client, binding)

        val result = subject.ensureDeviceRegistered(USER_DID)

        assertEquals(USER_DID, result)
    }

    @Test
    fun `ensureDeviceRegistered fails closed and throws when readiness is blocked`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID) } returns
            DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED)
        val subject = MLSDeviceManager(client, binding)

        var exception: DeviceAuthBindingException? = null
        try {
            subject.ensureDeviceRegistered(USER_DID)
            org.junit.Assert.fail("Expected DeviceAuthBindingException")
        } catch (e: DeviceAuthBindingException) {
            exception = e
        }
        assertEquals(DeviceAuthBindingFailure.DEVICE_REVOKED, exception?.failure)
    }

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        val SIGNING_KEY = ByteArray(32) { it.toByte() }
    }
}
