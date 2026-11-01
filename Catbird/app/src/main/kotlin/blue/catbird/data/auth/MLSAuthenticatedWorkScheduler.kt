package blue.catbird.data.auth

import android.content.Context
import androidx.work.WorkManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.workers.MLSSyncWorker

/**
 * Schedules post-authentication background workers.
 *
 * Enforces `ctl #2`: `MLSSyncWorker` is ONLY scheduled when `mlsEnabled == true`
 * (off by default on fresh install/sign-in), whereas `BskyPushTokenSyncWorker`
 * runs unconditionally for standard Bluesky DMs and social notifications.
 */
internal object MLSAuthenticatedWorkScheduler {
    fun scheduleAfterAuthentication(context: Context) {
        val mlsEnabled = SettingsRepository(context.applicationContext).mlsChatEnabled
        scheduleAfterAuthentication(WorkManager.getInstance(context), mlsEnabled = mlsEnabled)
    }

    internal fun scheduleAfterAuthentication(
        workManager: WorkManager,
        mlsEnabled: Boolean = false,
    ) {
        BskyPushTokenSyncWorker.enqueueSync(workManager)
        if (mlsEnabled) {
            MLSSyncWorker.enqueuePeriodicSync(workManager)
        }
    }

    fun cancel(context: Context) {
        cancel(WorkManager.getInstance(context))
    }

    internal fun cancel(workManager: WorkManager) {
        MLSSyncWorker.cancelPeriodicSync(workManager)
        BskyPushTokenSyncWorker.cancelSync(workManager)
    }
}
