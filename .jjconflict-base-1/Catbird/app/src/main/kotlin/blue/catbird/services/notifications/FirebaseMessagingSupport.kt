package blue.catbird.services.notifications

import android.content.Context
import android.util.Log
import blue.catbird.BuildConfig
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import java.util.concurrent.TimeUnit

object FirebaseMessagingSupport {
    private const val TAG = "FirebaseMessagingSupport"
    private const val TOKEN_TIMEOUT_SECONDS = 20L

    fun ensureFirebaseApp(context: Context): FirebaseApp? {
        FirebaseApp.getApps(context).firstOrNull()?.let { return it }

        runCatching { FirebaseApp.initializeApp(context) }
            .getOrNull()
            ?.let { return it }

        val options = manualOptionsOrNull() ?: run {
            Log.i(
                TAG,
                "Firebase Messaging is not configured. Add local CATBIRD_FIREBASE_* settings or resource-based Firebase config to enable FCM."
            )
            return null
        }

        return runCatching { FirebaseApp.initializeApp(context, options) }
            .onFailure { error ->
                Log.w(TAG, "Failed to initialize FirebaseApp from local configuration: ${error.message}")
            }
            .getOrNull()
    }

    suspend fun currentTokenOrNull(context: Context): String? {
        ensureFirebaseApp(context) ?: return null

        return runCatching {
            Tasks.await(
                FirebaseMessaging.getInstance().token,
                TOKEN_TIMEOUT_SECONDS,
                TimeUnit.SECONDS
            )
        }.onFailure { error ->
            Log.w(TAG, "Failed to fetch FCM token: ${error.message}")
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun manualOptionsOrNull(): FirebaseOptions? {
        val applicationId = BuildConfig.CATBIRD_FIREBASE_APPLICATION_ID.takeIf { it.isNotBlank() }
            ?: return null
        val apiKey = BuildConfig.CATBIRD_FIREBASE_API_KEY.takeIf { it.isNotBlank() }
            ?: return null
        val projectId = BuildConfig.CATBIRD_FIREBASE_PROJECT_ID.takeIf { it.isNotBlank() }
            ?: return null
        val senderId = BuildConfig.CATBIRD_FIREBASE_GCM_SENDER_ID.takeIf { it.isNotBlank() }
            ?: return null

        return FirebaseOptions.Builder()
            .setApplicationId(applicationId)
            .setApiKey(apiKey)
            .setProjectId(projectId)
            .setGcmSenderId(senderId)
            .apply {
                BuildConfig.CATBIRD_FIREBASE_STORAGE_BUCKET
                    .takeIf { it.isNotBlank() }
                    ?.let(::setStorageBucket)
            }
            .build()
    }
}
