package blue.catbird.services.notifications

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.NotificationReason
import blue.catbird.mls.CatbirdFirebaseMessagingService
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.workers.MLSKeyPackageRefreshWorker
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import javax.inject.Inject

/**
 * Manifest-registered FCM service inheriting clean-slate `chat.entry` decryption
 * from [CatbirdFirebaseMessagingService] while preserving Bluesky social push
 * delivery (`SocialPushPayload` + `BskyPushTokenSyncWorker`).
 */
@AndroidEntryPoint
class MLSNotificationHandler : CatbirdFirebaseMessagingService() {
    @Inject lateinit var sessionManager: SessionManager

    @Inject lateinit var settingsRepository: SettingsRepository

    @Inject lateinit var unreadNotificationsManager: UnreadNotificationsManager

    @Inject lateinit var notificationPrefsRepository: NotificationPrefsRepository

    override fun onNewToken(token: String) {
        if (token.isBlank()) {
            Timber.w("Ignoring blank FCM token refresh")
            return
        }
        Timber.i("FCM token refreshed; syncing Bluesky push token and notifying MlsSdkManager")
        BskyPushTokenSyncWorker.enqueueSync(applicationContext, token)
        sdkManager.onNewFcmToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data.isEmpty()) {
            Timber.d("Ignoring push without data payload")
            return
        }

        val wake = parseAccountWake(data)
        if (wake != null) {
            if (!settingsRepository.notifyDirectMessages || !sdkManager.isMlsChatEnabled()) {
                Timber.i(
                    "Suppressing MLS message push (notifyDMs=${settingsRepository.notifyDirectMessages}, " +
                        "mlsEnabled=${sdkManager.isMlsChatEnabled()})",
                )
                return
            }
            val preview =
                handleMlsPushWake(
                    context = applicationContext,
                    storageRoot = sdkManager.storageRootPath(),
                    keystore = keyStoreBridge,
                    transport = sdkManager.pushFetchTransportOrNull(),
                    wake = wake,
                )
            if (preview.receiptVerified && !preview.fallbackGeneric) {
                sdkManager.onVerifiedPushCommitted(wake.recipientAccountHash)
            }
            return
        }

        val type = data["type"]
        if (type == TYPE_KEY_PACKAGE_LOW || type == LEGACY_TYPE_KEY_PACKAGE_LOW) {
            if (sessionManager.getGatewaySession() != null && sdkManager.isMlsChatEnabled()) {
                MLSKeyPackageRefreshWorker.enqueue(applicationContext)
            }
            return
        }

        val payload = SocialPushPayload.fromData(data)
        if (payload != null) {
            runBlocking { handleSocialPush(data, payload) }
        } else {
            Timber.w("Unknown push type: $type")
        }
    }

    private suspend fun handleSocialPush(
        data: Map<String, String>,
        payload: SocialPushPayload,
    ) {
        if (SocialNotificationRenderer.shouldSuppressPush(data, payload)) {
            Timber.i("Suppressing cloaked or spam-labeled social push (reason=%s)", payload.reason.apiValue)
            return
        }
        unreadNotificationsManager.invalidateCache()
        if (!notificationPrefsRepository.isPushEnabled(payload.reason)) {
            return
        }

        val legacyAllowed =
            when (payload.reason) {
                NotificationReason.LIKE -> settingsRepository.notifyLikes
                NotificationReason.REPOST -> settingsRepository.notifyReposts
                NotificationReason.FOLLOW -> settingsRepository.notifyFollows
                NotificationReason.MENTION -> settingsRepository.notifyMentions
                NotificationReason.REPLY -> settingsRepository.notifyReplies
                NotificationReason.QUOTE -> settingsRepository.notifyQuotes
                else -> true
            }
        if (!legacyAllowed) return

        val isForegrounded =
            try {
                ProcessLifecycleOwner
                    .get()
                    .lifecycle.currentState
                    .isAtLeast(Lifecycle.State.RESUMED)
            } catch (_: Throwable) {
                false
            }
        if (isForegrounded) return

        SocialNotificationRenderer.show(this, payload)
    }

    companion object {
        private const val TYPE_KEY_PACKAGE_LOW = "key_package_replenish_request"
        private const val LEGACY_TYPE_KEY_PACKAGE_LOW = "keyPackageLowInventory"
    }
}
