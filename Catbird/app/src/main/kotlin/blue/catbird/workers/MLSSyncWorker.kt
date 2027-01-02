package blue.catbird.workers

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.mls.MlsSdkManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Periodic and content-free-wake WorkManager catch-up sync for clean-slate MLS
 * (only scheduled when `mlsChatEnabled == true` per `ctl #2`).
 */
@HiltWorker
class MLSSyncWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val sdkManager: MlsSdkManager,
    ) : CoroutineWorker(context, params) {
        companion object {
            const val WORK_NAME = "mls_sync_work"
            const val PUSH_CATCHUP_WORK_NAME = "mls_push_catchup_sync"
            const val KEY_CONVERSATION_ID = "conversation_id"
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

            /**
             * Enqueues a one-shot background `getEntries` catch-up sync when a content-free
             * channel push wake (>100 leaves or omitted ciphertext) arrives without inline decrypt.
             */
            fun enqueueImmediateSync(
                context: Context,
                conversationId: String? = null,
            ) {
                runCatching {
                    enqueueImmediateSync(WorkManager.getInstance(context), conversationId)
                }.onFailure { err ->
                    Timber.d(err, "WorkManager unavailable for immediate MLS push catch-up sync")
                }
            }

            internal fun enqueueImmediateSync(
                workManager: WorkManager,
                conversationId: String? = null,
            ) {
                workManager.enqueueUniqueWork(
                    PUSH_CATCHUP_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    buildImmediateSyncRequest(conversationId),
                )
            }

            fun cancelPeriodicSync(context: Context) {
                cancelPeriodicSync(WorkManager.getInstance(context))
            }

            internal fun cancelPeriodicSync(workManager: WorkManager) {
                workManager.cancelUniqueWork(WORK_NAME)
            }

            internal fun buildImmediateSyncRequest(conversationId: String? = null): OneTimeWorkRequest {
                val builder =
                    OneTimeWorkRequestBuilder<MLSSyncWorker>()
                        .setConstraints(periodicConstraints())
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                if (!conversationId.isNullOrBlank()) {
                    builder.setInputData(
                        Data
                            .Builder()
                            .putString(KEY_CONVERSATION_ID, conversationId)
                            .build(),
                    )
                }
                return builder.build()
            }

            internal fun buildPeriodicRequest(): PeriodicWorkRequest =
                PeriodicWorkRequestBuilder<MLSSyncWorker>(
                    REPEAT_INTERVAL_MINUTES,
                    TimeUnit.MINUTES,
                    FLEX_INTERVAL_MINUTES,
                    TimeUnit.MINUTES,
                ).setConstraints(periodicConstraints())
                    .build()

            internal fun periodicConstraints(): Constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
        }

        override suspend fun doWork(): Result {
            if (!sdkManager.isMlsChatEnabled()) {
                return Result.success()
            }
            return try {
                sdkManager.runBackgroundWork(refreshStateOnResume = false) {
                    runCatching { sdkManager.sync(refreshState = false) }
                        .onFailure {
                            Timber.d(it, "Background MLS catch-up sync deferred; refreshing local snapshot")
                        }
                    sdkManager.refreshStateFromSdk(conversationId = null)
                }
                Timber.d("Background MLS sync completed silently")
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Background MLS sync failed")
                Result.retry()
            }
        }
    }
