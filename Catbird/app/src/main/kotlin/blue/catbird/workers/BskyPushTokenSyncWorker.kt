package blue.catbird.workers

import android.content.Context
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
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.services.notifications.BskyPushRegistrar
import blue.catbird.services.notifications.FirebaseMessagingSupport
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.util.concurrent.TimeUnit

@HiltWorker
class BskyPushTokenSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val registrar: BskyPushRegistrar,
    private val authRepository: AuthRepository,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val did = registrationTarget(authRepository.authState.value)
        if (did == null) {
            Timber.d("Skipping Bsky push sync: nobody is signed in")
            return Result.success()
        }

        val pushToken = inputData.getString(KEY_PUSH_TOKEN)?.takeIf { it.isNotBlank() }
            ?: FirebaseMessagingSupport.currentTokenOrNull(applicationContext)

        if (pushToken.isNullOrBlank()) {
            Timber.d("No FCM token available for Bsky push sync")
            return Result.success()
        }

        val result = registrar.register(pushToken, did)
        return if (result.isSuccess) {
            Result.success()
        } else {
            if (runAttemptCount < MAX_RUN_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    companion object {
        /**
         * The account to register this device's push token for: the signed-in one, and nobody
         * when the app is signed out. A saved account can still be selected in the session
         * store while the app shows the sign-in screen; it must not start receiving pushes.
         */
        internal fun registrationTarget(state: AuthState): String? =
            (state as? AuthState.Authenticated)?.did

        const val KEY_PUSH_TOKEN = "push_token"
        const val UNIQUE_WORK_NAME = "bsky-push-token-sync"
        private const val MAX_RUN_ATTEMPTS = 3
        private const val BACKOFF_SECONDS = 30L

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
            OneTimeWorkRequestBuilder<BskyPushTokenSyncWorker>()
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
    }
}
