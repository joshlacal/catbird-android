package blue.catbird.workers

import android.content.Context
import android.os.Build
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.data.auth.GatewaySessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.mls.MLSCredentialStore
import blue.catbird.services.notifications.FirebaseMessagingSupport
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.client.gatewayRestoreSession
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdMlsChatRegisterDeviceInput
import blue.catbird.petrel.generated.registerDevice
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.TimeUnit

@HiltWorker
class MLSPushTokenSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
    private val credentialStore: MLSCredentialStore,
    private val settingsRepository: SettingsRepository,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val session = sessionManager.getGatewaySession()
        if (session == null) {
            Timber.i("Skipping MLS push token sync because no gateway session is available")
            return Result.success()
        }

        val pushToken = inputData.getString(KEY_PUSH_TOKEN)
            ?.takeIf { it.isNotBlank() }
            ?: FirebaseMessagingSupport.currentTokenOrNull(applicationContext)

        if (pushToken.isNullOrBlank()) {
            Timber.i("Skipping MLS push token sync because no FCM token is available")
            return Result.success()
        }

        val deviceUuid = credentialStore.getDeviceUuid(session.did)
        if (deviceUuid.isNullOrBlank()) {
            Timber.w("Cannot sync MLS push token before MLS device registration")
            return retryOrTerminalFailure(
                reason = "MLS device registration missing",
                responseCode = null,
            )
        }

        return try {
            syncPushToken(session, deviceUuid, pushToken)
        } catch (error: Exception) {
            Timber.e(error, "Failed to synchronize MLS push token")
            retryOrTerminalFailure(
                reason = error.message ?: error.javaClass.simpleName,
                responseCode = null,
            )
        }
    }

    private suspend fun syncPushToken(
        session: GatewaySessionData,
        deviceUuid: String,
        pushToken: String,
    ): Result {
        atProtoClient.gatewayRestoreSession(session.did)
            ?: throw IllegalStateException("No persisted gateway session for ${session.did}")
        configureDefaultServiceDIDs()

        val response = atProtoClient.blue.catbird.mlsChat.registerDevice(
            BlueCatbirdMlsChatRegisterDeviceInput(
                deviceName = deviceName(),
                deviceUUID = deviceUuid,
                keyPackages = emptyList(),
                signaturePublicKey = Bytes(ByteArray(0)),
                pushToken = pushToken.trim(),
            )
        )

        if (response.data != null) {
            settingsRepository.clearMlsPushTokenTerminalFailure()
            Timber.i("Synchronized MLS push token for ${session.did.take(16)}...")
            return Result.success()
        }

        Timber.w(
            "MLS push token sync failed: HTTP ${response.responseCode} " +
                "body=${response.errorBody}"
        )
        val reason = "HTTP ${response.responseCode}: ${response.errorBody ?: "empty response"}"
        return if (shouldRetryResponse(response.responseCode)) {
            retryOrTerminalFailure(reason = reason, responseCode = response.responseCode)
        } else {
            recordTerminalFailure(
                settingsRepository = settingsRepository,
                responseCode = response.responseCode,
                reason = reason,
                attempts = runAttemptCount + 1,
            )
        }
    }

    private fun configureDefaultServiceDIDs() {
        atProtoClient.setServiceDID(BSKY_APPVIEW_DID, "app.bsky")
        atProtoClient.setServiceDID(BSKY_CHAT_DID, "chat.bsky")
    }

    private fun retryOrTerminalFailure(
        reason: String,
        responseCode: Int?,
    ): Result =
        if (runAttemptCount < MAX_RUN_ATTEMPTS) {
            Result.retry()
        } else {
            recordTerminalFailure(
                settingsRepository = settingsRepository,
                responseCode = responseCode,
                reason = reason,
                attempts = runAttemptCount + 1,
            )
        }

    companion object {
        const val KEY_PUSH_TOKEN = "push_token"
        const val UNIQUE_WORK_NAME = "mls_push_token_sync"
        private const val MAX_RUN_ATTEMPTS = 3
        private const val BACKOFF_SECONDS = 30L
        private const val BSKY_APPVIEW_DID = "did:web:api.bsky.app#bsky_appview"
        private const val BSKY_CHAT_DID = "did:web:api.bsky.chat#bsky_chat"

        fun enqueueSync(context: Context, pushToken: String? = null) {
            enqueueSync(WorkManager.getInstance(context), pushToken)
        }

        internal fun enqueueSync(workManager: WorkManager, pushToken: String? = null) {
            workManager.enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                buildRequest(pushToken),
            )
        }

        fun cancelSync(context: Context) {
            cancelSync(WorkManager.getInstance(context))
        }

        internal fun cancelSync(workManager: WorkManager) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        internal fun buildRequest(pushToken: String? = null): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<MLSPushTokenSyncWorker>()
                .setInputData(inputDataFor(pushToken))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_SECONDS,
                    TimeUnit.SECONDS,
                )
                .build()

        internal fun inputDataFor(pushToken: String? = null): Data =
            Data.Builder().apply {
                pushToken?.trim()?.takeIf { it.isNotBlank() }?.let {
                    putString(KEY_PUSH_TOKEN, it)
                }
            }.build()

        internal fun shouldRetryResponse(responseCode: Int): Boolean =
            responseCode == 0 || responseCode == 408 || responseCode == 429 || responseCode >= 500

        internal fun recordTerminalFailure(
            settingsRepository: SettingsRepository,
            responseCode: Int?,
            reason: String,
            attempts: Int,
            occurredAtMs: Long = System.currentTimeMillis(),
        ): Result {
            settingsRepository.recordMlsPushTokenTerminalFailure(
                responseCode = responseCode,
                reason = reason,
                attempts = attempts,
                occurredAtMs = occurredAtMs,
            )
            Timber.e(
                "MLS push token sync terminal failure after $attempts attempts " +
                    "(responseCode=${responseCode ?: "none"}): $reason",
            )
            return Result.failure()
        }

        internal fun deviceName(): String =
            deviceNameFor(Build.MANUFACTURER, Build.MODEL)

        internal fun deviceNameFor(manufacturer: String, model: String): String {
            val normalizedManufacturer = manufacturer.trim()
                .takeIf { it.isNotBlank() }
                ?.replaceFirstChar { first ->
                    if (first.isLowerCase()) first.titlecase(Locale.US) else first.toString()
                }
                ?: "Android"
            val normalizedModel = model.trim().ifBlank { "Device" }
            val displayName = if (normalizedModel.startsWith(normalizedManufacturer, ignoreCase = true)) {
                normalizedModel
            } else {
                "$normalizedManufacturer $normalizedModel"
            }
            return displayName.take(100)
        }
    }
}
