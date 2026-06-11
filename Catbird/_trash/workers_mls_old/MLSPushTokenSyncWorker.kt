package blue.catbird.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSAPIError
import blue.catbird.services.mls.MLSClient
import blue.catbird.services.mls.MLSError
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.petrel.client.ATProtoClient
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class MLSPushTokenSyncWorker @AssistedInject constructor(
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
            Log.i(TAG, "Skipping push token sync because no gateway session is available")
            return Result.success()
        }

        val pushToken = inputData.getString(KEY_PUSH_TOKEN)
            ?.takeIf { it.isNotBlank() }
            ?: FirebaseMessagingSupport.currentTokenOrNull(applicationContext)

        if (pushToken.isNullOrBlank()) {
            Log.i(TAG, "Skipping push token sync because no FCM token is available")
            return Result.success()
        }

        return try {
            prepareClients(session)
            mlsClient.registerPushToken(session.did, pushToken)
            Log.i(TAG, "Synchronized MLS push token for ${session.did}")
            Result.success()
        } catch (error: Exception) {
            Log.e(TAG, "Failed to synchronize MLS push token", error)
            if (shouldRetry(error)) Result.retry() else Result.failure()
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

    private fun shouldRetry(error: Exception): Boolean = when (error) {
        MLSError.ConfigurationError -> false
        is MLSAPIError.HttpError -> error.statusCode == 0 || error.statusCode >= 500
        is MLSError.NetworkError -> true
        else -> runAttemptCount < 3
    }

    companion object {
        private const val TAG = "MLSPushTokenSync"
        private const val UNIQUE_WORK_NAME = "mls_push_token_sync"
        private const val KEY_PUSH_TOKEN = "push_token"

        fun enqueueSync(context: Context, pushToken: String? = null) {
            val inputData = Data.Builder().apply {
                pushToken?.takeIf { it.isNotBlank() }?.let {
                    putString(KEY_PUSH_TOKEN, it)
                }
            }.build()

            val request = OneTimeWorkRequestBuilder<MLSPushTokenSyncWorker>()
                .setInputData(inputData)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
