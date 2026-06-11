package blue.catbird.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSClient
import blue.catbird.services.mls.MLSError
import blue.catbird.petrel.client.ATProtoClient
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class MLSKeyPackageRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
    private val mlsApiClient: MLSAPIClient,
    private val mlsClient: MLSClient
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val session = sessionManager.getGatewaySession()
        if (session == null) {
            Log.i(TAG, "Skipping key package refresh because no gateway session is available")
            return Result.success()
        }

        return try {
            prepareClients(session)
            mlsClient.ensureDeviceRegistered(session.did)
            val (available, uploaded) = mlsClient.monitorAndReplenishBundles(session.did)
            Log.i(
                TAG,
                "Handled key package replenish request for ${session.did}: available=$available uploaded=$uploaded"
            )
            Result.success()
        } catch (error: Exception) {
            Log.e(TAG, "Failed to replenish key packages from push request", error)
            if (error == MLSError.ConfigurationError) Result.failure() else Result.retry()
        }
    }

    private fun prepareClients(session: GatewaySessionData) {
        if (atProtoClient.currentGatewaySessionId() != session.gatewaySessionId ||
            atProtoClient.getDid() != session.did
        ) {
            atProtoClient.restoreGatewaySession(
                sessionId = session.gatewaySessionId,
                did = session.did,
                handle = session.handle
            )
        }

        mlsClient.configure(mlsApiClient, atProtoClient)
    }

    companion object {
        private const val TAG = "MLSKeyPackageRefresh"
        private const val UNIQUE_WORK_NAME = "mls_key_package_refresh"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<MLSKeyPackageRefreshWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
