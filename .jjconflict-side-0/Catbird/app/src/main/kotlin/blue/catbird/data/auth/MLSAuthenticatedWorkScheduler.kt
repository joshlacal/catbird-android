package blue.catbird.data.auth

import android.content.Context
import androidx.work.WorkManager
import blue.catbird.workers.MLSPushTokenSyncWorker
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.workers.MLSSyncWorker

/**
 * Work scheduled only after AuthRepository has awaited MLS session readiness.
 */
internal object MLSAuthenticatedWorkScheduler {
    fun scheduleAfterAuthentication(context: Context) {
        scheduleAfterAuthentication(WorkManager.getInstance(context))
    }

    internal fun scheduleAfterAuthentication(workManager: WorkManager) {
        MLSPushTokenSyncWorker.enqueueSync(workManager)
        MLSSyncWorker.enqueuePeriodicSync(workManager)
        BskyPushTokenSyncWorker.enqueueSync(workManager)
    }

    fun cancel(context: Context) {
        cancel(WorkManager.getInstance(context))
    }

    internal fun cancel(workManager: WorkManager) {
        MLSSyncWorker.cancelPeriodicSync(workManager)
        MLSPushTokenSyncWorker.cancelSync(workManager)
        BskyPushTokenSyncWorker.cancelSync(workManager)
    }
}
