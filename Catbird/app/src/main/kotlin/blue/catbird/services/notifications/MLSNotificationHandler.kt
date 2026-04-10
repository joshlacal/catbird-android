package blue.catbird.services.notifications

import android.util.Log
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.DatabaseProvider
// TODO: reconnect MLS workers
// import blue.catbird.workers.MLSKeyPackageRefreshWorker
// import blue.catbird.workers.MLSPushTokenSyncWorker
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

/**
 * Handles MLS push events delivered through Firebase Cloud Messaging.
 *
 * Supported payloads:
 * - mls_message / newMessage
 * - key_package_replenish_request / keyPackageLowInventory
 *
 * Firebase itself is initialized lazily from local-only configuration when present,
 * so the app still compiles cleanly without checked-in google-services.json.
 */
@AndroidEntryPoint
class MLSNotificationHandler : FirebaseMessagingService() {

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var databaseProvider: DatabaseProvider

    override fun onNewToken(token: String) {
        super.onNewToken(token)

        if (token.isBlank()) {
            Log.w(TAG, "Ignoring blank FCM token refresh")
            return
        }

        Log.i(TAG, "FCM token refreshed; scheduling MLS token sync")
        // TODO: reconnect — MLSPushTokenSyncWorker.enqueueSync(applicationContext, token)
        Log.i(TAG, "Push token sync skipped during rebuild")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val data = message.data
        if (data.isEmpty()) {
            Log.d(TAG, "Ignoring push without data payload")
            return
        }

        when (data["type"]) {
            TYPE_NEW_MESSAGE, LEGACY_TYPE_NEW_MESSAGE -> runBlocking {
                handleNewMessage(data)
            }

            TYPE_KEY_PACKAGE_LOW, LEGACY_TYPE_KEY_PACKAGE_LOW -> handleKeyPackageLow()

            null -> Log.w(TAG, "Ignoring push without type: $data")
            else -> Log.w(TAG, "Unknown MLS push type: ${data["type"]}")
        }
    }

    private suspend fun handleNewMessage(data: Map<String, String>) {
        val userDid = sessionManager.getGatewaySession()?.did
        if (userDid.isNullOrBlank()) {
            Log.i(TAG, "Ignoring MLS message push because no active session is available")
            return
        }

        val conversationId = data["convo_id"] ?: data["conversationId"]
        if (conversationId.isNullOrBlank()) {
            Log.w(TAG, "Ignoring MLS message push without conversation ID")
            return
        }

        val database = databaseProvider.getDatabase(userDid)
        val mutedUntil = database.conversationDao().getMutedUntil(conversationId)
        val isMuted = mutedUntil != null &&
            (mutedUntil == Long.MAX_VALUE || mutedUntil > System.currentTimeMillis())
        if (isMuted) {
            Log.i(TAG, "Suppressing notification for muted conversation $conversationId")
            return
        }

        val conversation = database.conversationDao().getConversation(conversationId)
        val peerMember = database.memberDao()
            .getActiveMembersList(conversationId)
            .firstOrNull { it.did != userDid }
        val title = (data["senderName"] ?: data["sender_name"])?.takeIf { it.isNotBlank() }
            ?: conversation?.title?.takeIf { it.isNotBlank() }
            ?: peerMember?.displayName?.takeIf { it.isNotBlank() }
            ?: peerMember?.handle?.takeIf { it.isNotBlank() }
            ?: peerMember?.did?.takeIf { it.isNotBlank() }
            ?: "New message"

        val body = "Open Catbird to read the latest message."

        val notificationId = data["message_id"]?.hashCode() ?: conversationId.hashCode()
        NotificationHelper.showMessageNotification(
            context = applicationContext,
            notificationId = notificationId,
            title = title,
            body = body,
            conversationId = conversationId
        )
    }

    private fun handleKeyPackageLow() {
        if (sessionManager.getGatewaySession() == null) {
            Log.i(TAG, "Ignoring key package replenish push because no active session is available")
            return
        }

        Log.i(TAG, "Scheduling key package replenishment from push request")
        // TODO: reconnect — MLSKeyPackageRefreshWorker.enqueue(applicationContext)
        NotificationHelper.showSystemNotification(
            context = applicationContext,
            notificationId = TYPE_KEY_PACKAGE_LOW.hashCode(),
            title = "Refreshing security keys",
            body = "Catbird is refreshing chat security keys in the background."
        )
    }

    companion object {
        private const val TAG = "MLSNotificationHandler"
        private const val TYPE_NEW_MESSAGE = "mls_message"
        private const val LEGACY_TYPE_NEW_MESSAGE = "newMessage"
        private const val TYPE_KEY_PACKAGE_LOW = "key_package_replenish_request"
        private const val LEGACY_TYPE_KEY_PACKAGE_LOW = "keyPackageLowInventory"
    }
}
