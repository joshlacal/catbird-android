package blue.catbird.workers

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import blue.catbird.mls.MLSKeyPackageManager
import blue.catbird.mls.MLSSyncEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

/**
 * Background worker for MLS sync and key package replenishment.
 * Runs periodically via WorkManager to keep state fresh when backgrounded.
 */
@HiltWorker
class MLSSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncEngine: MLSSyncEngine,
    private val keyPackageManager: MLSKeyPackageManager,
) : CoroutineWorker(context, params) {

    companion object {
        const val WORK_NAME = "mls_sync_work"
    }

    override suspend fun doWork(): Result {
        return try {
            syncEngine.syncWithServer(fullSync = false)
            keyPackageManager.replenishIfNeeded()
            Timber.d("Background MLS sync completed")
            Result.success()
        } catch (e: Exception) {
            Timber.e(e, "Background MLS sync failed")
            Result.retry()
        }
    }
}
