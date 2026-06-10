package blue.catbird.workers

import androidx.work.NetworkType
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
}
