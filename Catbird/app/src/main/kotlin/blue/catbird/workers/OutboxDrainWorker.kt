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
import blue.catbird.data.outbox.OutboxManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * One-shot drain of the offline outbox, scheduled by `OutboxManagerImpl` for the earliest
 * `scheduledAt` of a waiting action. Shares `OutboxManagerImpl.drainMutex` with in-process
 * drains, so a worker run and a foreground drain never send the same action concurrently.
 */
@HiltWorker
class OutboxDrainWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val outboxManager: OutboxManager,
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result =
            try {
                val result = outboxManager.drainQueue()
                Timber.d("OutboxDrainWorker drained: $result")
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "OutboxDrainWorker drain failed; WorkManager will retry")
                Result.retry()
            }

        companion object {
            const val WORK_NAME = "outbox_drain_work"

            internal fun buildRequest(delayMs: Long): OneTimeWorkRequest =
                OneTimeWorkRequestBuilder<OutboxDrainWorker>()
                    .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    ).build()

            /** REPLACE: the newest schedule reflects the earliest waiting action. */
            internal fun enqueue(
                workManager: WorkManager,
                delayMs: Long,
            ) {
                workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, buildRequest(delayMs))
            }
        }
    }
