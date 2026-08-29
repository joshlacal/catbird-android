package blue.catbird.workers

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

class MLSSyncWorkerTest {

    @Test
    fun `periodic sync constants stay inside WorkManager bounds`() {
        assertEquals("mls_sync_work", MLSSyncWorker.WORK_NAME)
        assertEquals(30L, MLSSyncWorker.REPEAT_INTERVAL_MINUTES)
        assertEquals(15L, MLSSyncWorker.FLEX_INTERVAL_MINUTES)
    }

    @Test
    fun `periodic sync requires network connectivity`() {
        assertEquals(
            NetworkType.CONNECTED,
            MLSSyncWorker.periodicConstraints().requiredNetworkType,
        )
    }

    @Test
    fun `cancel periodic sync cancels unique work name`() {
        val workManager = mockk<WorkManager>(relaxed = true)

        MLSSyncWorker.cancelPeriodicSync(workManager)

        verify(exactly = 1) {
            workManager.cancelUniqueWork(MLSSyncWorker.WORK_NAME)
        }
    }

    @Test
    fun `enqueue periodic sync schedules unique update work`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val request = slot<PeriodicWorkRequest>()

        MLSSyncWorker.enqueuePeriodicSync(workManager)

        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(
                MLSSyncWorker.WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                capture(request),
            )
        }
        assertEquals(
            NetworkType.CONNECTED,
            request.captured.workSpec.constraints.requiredNetworkType,
        )
    }
}
