package blue.catbird.mls

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MLSSessionLifecycleTest {

    private val deviceManager = mockk<MLSDeviceManager>()
    private val keyPackageManager = mockk<MLSKeyPackageManager>()
    private val syncEngine = mockk<MLSSyncEngine>()
    private val mlsClient = mockk<MLSClient>()

    @Test
    fun `initializeForAuthenticatedUser registers replenishes verifies and full syncs`() = runTest {
        val subject = subject(StandardTestDispatcher(testScheduler))
        coEvery { deviceManager.ensureDeviceRegistered(USER_DID, any()) } returns USER_DID
        coEvery { keyPackageManager.replenishIfNeeded() } just Runs
        every { mlsClient.getServerKeyPackageCount() } returns 2u
        coEvery { syncEngine.syncWithServer(fullSync = true) } just Runs

        val result = subject.initializeForAuthenticatedUser(USER_DID, 1L)

        assertTrue(result)
        coVerify(exactly = 1) { deviceManager.ensureDeviceRegistered(USER_DID, any()) }
        coVerify(exactly = 1) { keyPackageManager.replenishIfNeeded() }
        verify(exactly = 1) { mlsClient.getServerKeyPackageCount() }
        coVerify(exactly = 1) { syncEngine.syncWithServer(fullSync = true) }
    }

    @Test
    fun `initializeForAuthenticatedUser aborts full sync when key packages are absent`() = runTest {
        val subject = subject(StandardTestDispatcher(testScheduler))
        coEvery { deviceManager.ensureDeviceRegistered(USER_DID, any()) } returns USER_DID
        coEvery { keyPackageManager.replenishIfNeeded() } just Runs
        every { mlsClient.getServerKeyPackageCount() } returns 0u

        val result = subject.initializeForAuthenticatedUser(USER_DID, 1L)

        assertFalse(result)
        verify(exactly = 3) { mlsClient.getServerKeyPackageCount() }
        coVerify(exactly = 0) { syncEngine.syncWithServer(fullSync = true) }
    }

    private fun subject(dispatcher: CoroutineDispatcher): MLSSessionLifecycle =
        MLSSessionLifecycle(
            deviceManager = deviceManager,
            keyPackageManager = keyPackageManager,
            syncEngine = syncEngine,
            mlsClient = mlsClient,
            ioDispatcher = dispatcher,
        )

    private companion object {
        const val USER_DID = "did:plc:alice"
    }
}
