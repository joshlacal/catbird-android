package blue.catbird.services.notifications

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.workers.MLSPushTokenSyncWorker
import blue.catbird.workers.BskyPushTokenSyncWorker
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

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var unreadNotificationsManager: blue.catbird.data.notifications.UnreadNotificationsManager

    @Inject
    lateinit var notificationPrefsRepository: blue.catbird.data.repository.NotificationPrefsRepository

    @VisibleForTesting
    fun attachForTesting(
        context: Context,
        sessionManager: SessionManager,
        databaseProvider: DatabaseProvider,
        settingsRepository: SettingsRepository,
    ) {
        if (baseContext == null) {
            attachBaseContext(context)
        }
        this.sessionManager = sessionManager
        this.databaseProvider = databaseProvider
        this.settingsRepository = settingsRepository
    }
    override fun onNewToken(token: String) {
        super.onNewToken(token)

        if (token.isBlank()) {
            Log.w(TAG, "Ignoring blank FCM token refresh")
            return
        }

        Log.i(TAG, "FCM token refreshed; scheduling MLS and Bsky token sync")
        MLSPushTokenSyncWorker.enqueueSync(applicationContext, token)
        BskyPushTokenSyncWorker.enqueueSync(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val data = message.data
        if (data.isEmpty()) {
            Log.d(TAG, "Ignoring push without data payload")
            return
        }

        val type = data["type"]
        when (type) {
            EncryptedRequestPush.TYPE -> {
                val request = EncryptedRequestPush.parse(data) ?: return
                val did = resolveRecipientDID(request.recipientAccount) ?: return
                if (!settingsRepository.notifyDirectMessages) return
                // Generic and cache-only: no decrypt, attachment fetch, receipt or reply action.
                runBlocking {
                    val retained = databaseProvider.getDatabase(did)
                        .directRequestDao().view(did, request.conversationId)
                    if (retained?.consent == "CLOSED") return@runBlocking
                    val isPermittedPreview = retained != null &&
                        retained.consent == "INCOMING_PENDING" &&
                        retained.firstMessageID == request.messageId &&
                        retained.canPreview &&
                        !retained.previewText.isNullOrBlank() &&
                        (System.currentTimeMillis() - retained.updatedAtMs) <= PREVIEW_CACHE_EXPIRY_MS
                    val body = if (isPermittedPreview) retained.previewText else "Open Catbird to view the request."
                    NotificationHelper.showMessageNotification(applicationContext,
                        (request.recipientAccount + request.eventId).hashCode(),
                        "New encrypted message request", body,
                        request.conversationId, messageId = request.messageId,
                        allowMessageActions = false, recipientAccount = request.recipientAccount)
                }
            }

            TYPE_NEW_MESSAGE, LEGACY_TYPE_NEW_MESSAGE -> {
                if (!settingsRepository.notifyDirectMessages) {
                    Log.i(TAG, "Suppressing MLS message notification due to user preference")
                    return
                }
                runBlocking {
                    handleNewMessage(data)
                }
            }

            TYPE_KEY_PACKAGE_LOW, LEGACY_TYPE_KEY_PACKAGE_LOW -> handleKeyPackageLow()

            else -> {
                val payload = SocialPushPayload.fromData(data)
                if (payload != null) {
                    runBlocking {
                        handleSocialPush(payload)
                    }
                } else {
                    Log.w(TAG, "Ignoring unknown push type")
                }
            }
        }
    }

    private suspend fun handleSocialPush(payload: SocialPushPayload) {
        unreadNotificationsManager.invalidateCache()

        val isEnabled = notificationPrefsRepository.isPushEnabled(payload.reason)
        if (!isEnabled) {
            Log.i(TAG, "Suppressing social push due to user preference: ${payload.reason}")
            return
        }

        // Secondary check against legacy settings
        val legacyAllowed = when (payload.reason) {
            blue.catbird.domain.model.NotificationReason.LIKE -> settingsRepository.notifyLikes
            blue.catbird.domain.model.NotificationReason.REPOST -> settingsRepository.notifyReposts
            blue.catbird.domain.model.NotificationReason.FOLLOW -> settingsRepository.notifyFollows
            blue.catbird.domain.model.NotificationReason.MENTION -> settingsRepository.notifyMentions
            blue.catbird.domain.model.NotificationReason.REPLY -> settingsRepository.notifyReplies
            blue.catbird.domain.model.NotificationReason.QUOTE -> settingsRepository.notifyQuotes
            else -> true
        }
        if (!legacyAllowed) {
            Log.i(TAG, "Suppressing social push due to legacy settings: ${payload.reason}")
            return
        }

        // Check if app is foregrounded
        val isForegrounded = try {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState
                .isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        } catch (_: Throwable) {
            false
        }

        if (isForegrounded) {
            Log.d(TAG, "App is foregrounded; suppressing notification banner for ${payload.reason}")
            return
        }

        SocialNotificationRenderer.show(this, payload)
    }

    private suspend fun handleNewMessage(data: Map<String, String>) {
        if (!settingsRepository.notifyDirectMessages) {
            Log.i(TAG, "Suppressing MLS message notification due to user preference")
            return
        }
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

        val messageId = data["message_id"]
        val notificationId = messageId?.hashCode() ?: conversationId.hashCode()
        NotificationHelper.showMessageNotification(
            context = applicationContext,
            notificationId = notificationId,
            title = title,
            body = body,
            conversationId = conversationId,
            isBsky = false,
            messageId = messageId
        )
    }

    private fun handleKeyPackageLow() {
        if (sessionManager.getGatewaySession() == null) {
            Log.i(TAG, "Ignoring key package replenish push because no active session is available")
            return
        }

        Log.i(TAG, "Scheduling key package replenishment from push request")
        blue.catbird.workers.MLSKeyPackageRefreshWorker.enqueue(applicationContext)
        NotificationHelper.showSystemNotification(
            context = applicationContext,
            notificationId = TYPE_KEY_PACKAGE_LOW.hashCode(),
            title = "Refreshing security keys",
            body = "Catbird is refreshing chat security keys in the background."
        )
    }

    private fun resolveRecipientDID(accountHash: String): String? {
        val activeDid = sessionManager.getGatewaySession()?.did
        if (activeDid != null && EncryptedRequestPush.accountMatches(accountHash, activeDid)) {
            return activeDid
        }
        for (did in sessionManager.getAccountsMetadata().keys) {
            if (EncryptedRequestPush.accountMatches(accountHash, did)) {
                return did
            }
        }
        return null
    }

    companion object {
        private const val TAG = "MLSNotificationHandler"
        private const val TYPE_NEW_MESSAGE = "mls_message"
        private const val LEGACY_TYPE_NEW_MESSAGE = "newMessage"
        private const val TYPE_KEY_PACKAGE_LOW = "key_package_replenish_request"
        private const val LEGACY_TYPE_KEY_PACKAGE_LOW = "keyPackageLowInventory"
        const val PREVIEW_CACHE_EXPIRY_MS = 300_000L
    }
}
