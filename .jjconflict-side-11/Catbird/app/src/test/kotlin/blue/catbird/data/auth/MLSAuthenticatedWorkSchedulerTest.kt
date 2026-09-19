package blue.catbird.data.auth

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import blue.catbird.workers.MLSPushTokenSyncWorker
import blue.catbird.workers.MLSSyncWorker
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

class MLSAuthenticatedWorkSchedulerTest {

    @Test
    fun `authenticated startup schedules push token sync and periodic MLS sync`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val pushRequest = slot<OneTimeWorkRequest>()
        val periodicRequest = slot<PeriodicWorkRequest>()

        MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(workManager)

        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                MLSPushTokenSyncWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                capture(pushRequest),
            )
        }
        verify(exactly = 1) {
            workManager.enqueueUniquePeriodicWork(
                MLSSyncWorker.WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                capture(periodicRequest),
            )
        }
        assertEquals(
            NetworkType.CONNECTED,
            pushRequest.captured.workSpec.constraints.requiredNetworkType,
        )
        assertEquals(
            NetworkType.CONNECTED,
            periodicRequest.captured.workSpec.constraints.requiredNetworkType,
        )
    }
}
