package blue.catbird.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import blue.catbird.services.mls.MLSSyncEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Background worker for synchronizing MLS messages and commits.
 * 
 * This worker runs periodically to ensure the app stays up-to-date
 * even when not in the foreground.
 */
@HiltWorker
class MLSSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncEngine: MLSSyncEngine
) : CoroutineWorker(context, params) {

    companion object {
        const val TAG = "MLSSyncWorker"
        const val WORK_NAME = "ml_sync_work"
    }

    override suspend fun doWork(): Result {
        Log.i(TAG, "Starting background sync work")
        
        return try {
            val result = syncEngine.syncAll()
            
            if (result.isSuccess) {
                Log.i(TAG, "Background sync completed successfully")
                Result.success()
            } else {
                Log.e(TAG, "Background sync failed: ${result.exceptionOrNull()?.message}")
                Result.retry()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during background sync", e)
            Result.retry()
        }
    }
}
