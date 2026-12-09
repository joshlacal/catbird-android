package blue.catbird.workers

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.mls.MlsSdkManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager catch-up sync for clean-slate MLS (only scheduled when
 * `mlsChatEnabled == true` per `ctl #2`).
 */
@HiltWorker
class MLSSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sdkManager: MlsSdkManager,
) : CoroutineWorker(context, params) {

    companion object {
        const val WORK_NAME = "mls_sync_work"
        const val REPEAT_INTERVAL_MINUTES = 30L
        const val FLEX_INTERVAL_MINUTES = 15L

        fun enqueuePeriodicSync(context: Context) {
            enqueuePeriodicSync(WorkManager.getInstance(context))
        }

        internal fun enqueuePeriodicSync(workManager: WorkManager) {
            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                buildPeriodicRequest(),
            )
        }

        fun cancelPeriodicSync(context: Context) {
            cancelPeriodicSync(WorkManager.getInstance(context))
        }

        internal fun cancelPeriodicSync(workManager: WorkManager) {
            workManager.cancelUniqueWork(WORK_NAME)
        }

        internal fun buildPeriodicRequest(): PeriodicWorkRequest =
            PeriodicWorkRequestBuilder<MLSSyncWorker>(
                REPEAT_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
                FLEX_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
            )
                .setConstraints(periodicConstraints())
                .build()

        internal fun periodicConstraints(): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
    }

    override suspend fun doWork(): Result {
        if (!sdkManager.isMlsChatEnabled()) {
            return Result.success()
        }
        return try {
            sdkManager.resumeFromBackground(refreshState = false)
            runCatching { sdkManager.sync(refreshState = false) }
                .onFailure { Timber.d(it, "Background MLS catch-up sync deferred; refreshing local snapshot") }
            sdkManager.refreshStateFromSdk(conversationId = null)
            sdkManager.prepareForBackground()
            Timber.d("Background MLS sync completed silently")
            Result.success()
        } catch (e: Exception) {
            Timber.e(e, "Background MLS sync failed")
            Result.retry()
        }
    }
}
