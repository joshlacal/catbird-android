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
import blue.catbird.mls.MlsSdkManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/**
 * One-shot key-package replenishment wake worker delegating to [MlsSdkManager].
 */
@HiltWorker
class MLSKeyPackageRefreshWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val sdkManager: MlsSdkManager,
    ) : CoroutineWorker(context, params) {
        companion object {
            const val WORK_NAME = "mls_key_package_refresh"
            private const val MAX_RETRY_ATTEMPTS = 3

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
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    ).build()
        }

        override suspend fun doWork(): Result {
            if (!sdkManager.isMlsChatEnabled()) {
                return Result.success()
            }
            return try {
                sdkManager.runBackgroundWork(refreshStateOnResume = true) {
                    // Key-package inventory check & replenishment runs inside resumeFromBackground
                    // while holding a foreground-safe background work lease.
                }
                Timber.d("Push-triggered key package replenishment completed")
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Push-triggered key package replenishment failed")
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
            }
        }
    }
