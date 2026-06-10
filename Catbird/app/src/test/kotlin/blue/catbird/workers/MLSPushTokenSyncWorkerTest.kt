package blue.catbird.workers

import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MLSPushTokenSyncWorkerTest {

    @Test
    fun `input data stores nonblank push token`() {
        val data = MLSPushTokenSyncWorker.inputDataFor(" fcm-token ")

        assertEquals("fcm-token", data.getString(MLSPushTokenSyncWorker.KEY_PUSH_TOKEN))
    }

    @Test
    fun `input data omits blank push token`() {
        val data = MLSPushTokenSyncWorker.inputDataFor("   ")

        assertNull(data.getString(MLSPushTokenSyncWorker.KEY_PUSH_TOKEN))
    }

    @Test
    fun `retry classifier retries transient responses only`() {
        assertTrue(MLSPushTokenSyncWorker.shouldRetryResponse(0))
        assertTrue(MLSPushTokenSyncWorker.shouldRetryResponse(429))
        assertTrue(MLSPushTokenSyncWorker.shouldRetryResponse(503))
        assertFalse(MLSPushTokenSyncWorker.shouldRetryResponse(400))
        assertFalse(MLSPushTokenSyncWorker.shouldRetryResponse(401))
        assertFalse(MLSPushTokenSyncWorker.shouldRetryResponse(404))
    }

    @Test
    fun `device name normalizes manufacturer and model`() {
        assertEquals(
            "Google Pixel 8",
            MLSPushTokenSyncWorker.deviceNameFor("google", "Pixel 8"),
        )
        assertEquals(
            "Android Pixel 8",
            MLSPushTokenSyncWorker.deviceNameFor("", "Pixel 8"),
        )
    }

    @Test
    fun `cancel sync cancels unique work name`() {
        val workManager = mockk<WorkManager>(relaxed = true)

        MLSPushTokenSyncWorker.cancelSync(workManager)

        verify(exactly = 1) {
            workManager.cancelUniqueWork(MLSPushTokenSyncWorker.UNIQUE_WORK_NAME)
        }
    }

    @Test
    fun `enqueue sync schedules unique replacement work with latest token`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val request = slot<OneTimeWorkRequest>()

        MLSPushTokenSyncWorker.enqueueSync(workManager, " fcm-token ")

        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                MLSPushTokenSyncWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                capture(request),
            )
        }
        assertEquals(
            "fcm-token",
            request.captured.workSpec.input.getString(MLSPushTokenSyncWorker.KEY_PUSH_TOKEN),
        )
        assertEquals(
            NetworkType.CONNECTED,
            request.captured.workSpec.constraints.requiredNetworkType,
        )
    }
}
