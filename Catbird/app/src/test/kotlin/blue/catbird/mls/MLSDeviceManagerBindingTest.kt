package blue.catbird.mls

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MLSDeviceManagerBindingTest {
    @Test
    fun `evaluates device readiness only after authoritative bridge sync`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true)
        val store = mockk<MLSCredentialStore>(relaxed = true)
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Ready(DEVICE_ID, 1L, SIGNING_KEY)
        every { store.isDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns true
        val subject = MLSDeviceManager(client, binding, publisher, store)

        val result = subject.ensureDeviceRegistered(USER_DID, sessionRevision)

        assertEquals(USER_DID, result)
        coVerifyOrder {
            bridge.sync(true)
            binding.evaluateDeviceReadiness(USER_DID, sessionRevision)
        }
    }

    @Test
    fun `ensureDeviceRegistered succeeds when readiness returns auto enrolled`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true)
        val store = mockk<MLSCredentialStore>(relaxed = true)
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Enrolled(DEVICE_ID, 1L, SIGNING_KEY)
        every { store.isDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns true
        val subject = MLSDeviceManager(client, binding, publisher, store)

        val result = subject.ensureDeviceRegistered(USER_DID, sessionRevision)

        assertEquals(USER_DID, result)
    }

    @Test
    fun `ensureDeviceRegistered fails closed and throws when readiness is blocked`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true)
        val store = mockk<MLSCredentialStore>(relaxed = true)
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED)
        val subject = MLSDeviceManager(client, binding, publisher, store)

        var exception: DeviceAuthBindingException? = null
        try {
            subject.ensureDeviceRegistered(USER_DID, sessionRevision)
            org.junit.Assert.fail("Expected DeviceAuthBindingException")
        } catch (e: DeviceAuthBindingException) {
            exception = e
        }
        assertEquals(DeviceAuthBindingFailure.DEVICE_REVOKED, exception?.failure)
    }

    @Test
    fun `ensureDeviceRegistered publishes record and caches when not yet published`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>()
        val store = mockk<MLSCredentialStore>()
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Ready(DEVICE_ID, 1L, SIGNING_KEY)
        every { store.isDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns false
        coEvery { publisher.publish(USER_DID, DEVICE_ID, SIGNING_KEY) } returns Unit
        every { store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns Unit

        val subject = MLSDeviceManager(client, binding, publisher, store)
        val result = subject.ensureDeviceRegistered(USER_DID, sessionRevision)

        assertEquals(USER_DID, result)
        coVerify(exactly = 1) { publisher.publish(USER_DID, DEVICE_ID, SIGNING_KEY) }
        io.mockk.verify(exactly = 1) { store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) }
    }

    @Test
    fun `ensureDeviceRegistered skips publishing when record already marked published in store`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>()
        val store = mockk<MLSCredentialStore>()
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Ready(DEVICE_ID, 1L, SIGNING_KEY)
        every { store.isDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns true

        val subject = MLSDeviceManager(client, binding, publisher, store)
        val result = subject.ensureDeviceRegistered(USER_DID, sessionRevision)

        assertEquals(USER_DID, result)
        coVerify(exactly = 0) { publisher.publish(any(), any(), any()) }
        io.mockk.verify(exactly = 0) { store.storeDeviceRecordPublished(any(), any(), any(), any()) }
    }

    @Test
    fun `ensureDeviceRegistered fails closed when publisher throws exception`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>()
        val store = mockk<MLSCredentialStore>()
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Ready(DEVICE_ID, 1L, SIGNING_KEY)
        every { store.isDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns false
        coEvery { publisher.publish(USER_DID, DEVICE_ID, SIGNING_KEY) } throws
            DeviceRecordSecurityException(DeviceRecordFailure.PUBLICATION_FAILED)

        val subject = MLSDeviceManager(client, binding, publisher, store)

        val error = assertThrows(DeviceRecordSecurityException::class.java) {
            kotlinx.coroutines.runBlocking { subject.ensureDeviceRegistered(USER_DID, sessionRevision) }
        }
        assertEquals(DeviceRecordFailure.PUBLICATION_FAILED, error.failure)
        io.mockk.verify(exactly = 0) { store.storeDeviceRecordPublished(any(), any(), any(), any()) }
    }

    @Test
    fun `ensureDeviceRegistered rethrows CancellationException directly without wrapping`() = runTest {
        val client = mockk<MLSClient>()
        val bridge = mockk<CatbirdClientBridge>()
        val binding = mockk<MLSDeviceAuthBinding>()
        val publisher = mockk<AndroidDeviceRecordPublisher>()
        val store = mockk<MLSCredentialStore>()
        every { client.ensureContext(USER_DID, sessionRevision) } returns bridge
        coEvery { bridge.sync(true) } returns mockk(relaxed = true)
        coEvery { binding.evaluateDeviceReadiness(USER_DID, sessionRevision) } returns
            DeviceReadinessResult.Ready(DEVICE_ID, 1L, SIGNING_KEY)
        every { store.isDeviceRecordPublished(USER_DID, DEVICE_ID, SIGNING_KEY, sessionRevision) } returns false
        coEvery { publisher.publish(USER_DID, DEVICE_ID, SIGNING_KEY) } throws CancellationException("coroutine cancelled")

        val subject = MLSDeviceManager(client, binding, publisher, store)

        val error = assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { subject.ensureDeviceRegistered(USER_DID, sessionRevision) }
        }
        assertEquals("coroutine cancelled", error.message)
    }

    @Test
    fun `typed ServerException 429 maps to DeviceLimitReachedException`() = runTest {
        val client = mockk<MLSClient>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID, sessionRevision) } throws OrchestratorBridgeException.ServerException(429u, "device limit exceeded")
        val subject = MLSDeviceManager(client, binding, mockk(), mockk())

        org.junit.Assert.assertThrows(DeviceLimitReachedException::class.java) {
            kotlinx.coroutines.runBlocking {
                subject.ensureDeviceRegistered(USER_DID, sessionRevision)
            }
        }
    }

    @Test
    fun `wording-only 429 message does not map to DeviceLimitReachedException`() = runTest {
        val client = mockk<MLSClient>()
        val binding = mockk<MLSDeviceAuthBinding>()
        every { client.ensureContext(USER_DID, sessionRevision) } throws RuntimeException("Error 429: device limit reached in network layer")
        val subject = MLSDeviceManager(client, binding, mockk(), mockk())

        val thrown = org.junit.Assert.assertThrows(RuntimeException::class.java) {
            kotlinx.coroutines.runBlocking {
                subject.ensureDeviceRegistered(USER_DID, sessionRevision)
            }
        }
        org.junit.Assert.assertFalse("Wording-only exception must not be mapped to DeviceLimitReachedException", thrown is DeviceLimitReachedException)
    }

    private companion object {
        val sessionRevision: Long get() = MLSStorageCoordinator.currentRevision(USER_DID)
        const val USER_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        val SIGNING_KEY = ByteArray(32) { it.toByte() }
    }
}
