package blue.catbird.workers

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.mls.MLSKeyPackageManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

/**
 * One-shot key-package replenishment, enqueued when the delivery service
 * pushes a `key_package_replenish_request` (server observed our KP inventory
 * running low). Delegates to [MLSKeyPackageManager.replenishIfNeeded], the
 * same guarded path the periodic [MLSSyncWorker] uses, so double-enqueue is
 * harmless.
 */
@HiltWorker
class MLSKeyPackageRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val keyPackageManager: MLSKeyPackageManager,
) : CoroutineWorker(context, params) {

    companion object {
        const val WORK_NAME = "mls_key_package_refresh"

        fun enqueue(context: Context) {
            enqueue(WorkManager.getInstance(context))
        }

        internal fun enqueue(workManager: WorkManager) {
            workManager.enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                buildRequest(),
            )
        }

        internal fun buildRequest(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<MLSKeyPackageRefreshWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
    }

    override suspend fun doWork(): Result {
        return try {
            keyPackageManager.replenishIfNeeded()
            Timber.d("Push-triggered key package replenishment completed")
            Result.success()
        } catch (e: Exception) {
            Timber.e(e, "Push-triggered key package replenishment failed")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
