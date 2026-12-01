package blue.catbird.data.auth

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.workers.MLSSyncWorker
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

class MLSAuthenticatedWorkSchedulerTest {

    @Test
    fun `fresh sign-in with mlsEnabled false schedules BskyPushTokenSyncWorker only and zero MLS background sync (ctl #2)`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val pushRequest = slot<OneTimeWorkRequest>()

        MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(workManager, mlsEnabled = false)

        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                BskyPushTokenSyncWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                capture(pushRequest),
            )
        }
        verify(exactly = 0) {
            workManager.enqueueUniquePeriodicWork(
                MLSSyncWorker.WORK_NAME,
                any(),
                any<PeriodicWorkRequest>(),
            )
        }
        assertEquals(
            NetworkType.CONNECTED,
            pushRequest.captured.workSpec.constraints.requiredNetworkType,
        )
    }

    @Test
    fun `authenticated startup with mlsEnabled true schedules both push token sync and periodic MLS sync`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        val pushRequest = slot<OneTimeWorkRequest>()
        val periodicRequest = slot<PeriodicWorkRequest>()

        MLSAuthenticatedWorkScheduler.scheduleAfterAuthentication(workManager, mlsEnabled = true)

        verify(exactly = 1) {
            workManager.enqueueUniqueWork(
                BskyPushTokenSyncWorker.UNIQUE_WORK_NAME,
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
