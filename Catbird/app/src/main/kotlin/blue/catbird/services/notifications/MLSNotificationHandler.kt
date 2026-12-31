package blue.catbird.services.notifications

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.notifications.UnreadNotificationsManager
import blue.catbird.data.repository.NotificationPrefsRepository
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.NotificationReason
import blue.catbird.mls.CatbirdFirebaseMessagingService
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.NotificationPreview
import blue.catbird.mls.PushFetchTransport
import blue.catbird.mls.PushKeystore
import blue.catbird.mls.PushWakePayload
import blue.catbird.workers.BskyPushTokenSyncWorker
import blue.catbird.workers.MLSKeyPackageRefreshWorker
import blue.catbird.workers.MLSSyncWorker
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import javax.inject.Inject

/**
 * Manifest-registered FCM service inheriting clean-slate `chat.entry` decryption
 * from [CatbirdFirebaseMessagingService] while preserving Bluesky social push
 * delivery (`SocialPushPayload` + `BskyPushTokenSyncWorker`) and Bluesky `chat_message`
 * notifications.
 */
@AndroidEntryPoint
class MLSNotificationHandler : CatbirdFirebaseMessagingService() {
    @Inject lateinit var sessionManager: SessionManager

    @Inject lateinit var gatewaySessionStore: AndroidGatewaySessionStore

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
        runBlocking {
            handleDataMessage(data = data, context = applicationContext)
        }
    }

    internal suspend fun handleDataMessage(
        data: Map<String, String>,
        context: Context = applicationContext,
        isForegroundedOverride: Boolean? = null,
    ) {
        val wake = parseAccountWake(data)
        val type = data["type"]
        when {
            wake != null -> handleMlsWakeIfAllowed(wake, context)
            type == TYPE_KEY_PACKAGE_LOW || type == LEGACY_TYPE_KEY_PACKAGE_LOW -> {
                if (sessionManager.getGatewaySession() != null && sdkManager.isMlsChatEnabled()) {
                    MLSKeyPackageRefreshWorker.enqueue(context)
                }
            }
            type == TYPE_CHAT_MESSAGE -> handleChatMessagePush(data, context, isForegroundedOverride)
            else -> {
                val payload = SocialPushPayload.fromData(data)
                if (payload != null) {
                    handleSocialPush(data, payload, context, isForegroundedOverride)
                } else {
                    Timber.w("Unknown push type: $type")
                }
            }
        }
    }

    internal var pushProcessorOverride:
        ((String, String, PushKeystore, PushFetchTransport?, PushWakePayload) -> NotificationPreview)? = null

    internal var immediateSyncEnqueuerOverride: ((Context, String) -> Unit)? = null

    private suspend fun handleMlsWakeIfAllowed(
        wake: PushWakePayload,
        context: Context,
    ) {
        if (!hasStoredSessionForAccountHash(wake.recipientAccountHash)) {
            Timber.i("Dropping MLS push wake for account without a stored session (hash=%s)", wake.recipientAccountHash)
            return
        }
        val isDeviceAddedSecurityWake = isDeviceAddedWakeKind(wake.kind)
        if (!sdkManager.isMlsChatEnabled() || (!isDeviceAddedSecurityWake && !settingsRepository.notifyDirectMessages)) {
            Timber.i(
                "Suppressing MLS message push (notifyDMs=${settingsRepository.notifyDirectMessages}, " +
                    "mlsEnabled=${sdkManager.isMlsChatEnabled()}, deviceAdded=$isDeviceAddedSecurityWake)",
            )
            return
        }
        val preview =
            handleMlsPushWake(
                context = context,
                storageRoot = sdkManager.storageRootPath(),
                keystore = keyStoreBridge,
                transport = sdkManager.pushFetchTransportOrNull(),
                wake = wake,
                pushProcessor = pushProcessorOverride,
            )
        if (isDeviceAddedSecurityWake) {
            sdkManager.recordDeviceAddedPushAlert(wake.conversationId)
        } else if (preview.receiptVerified && !preview.fallbackGeneric) {
            sdkManager.onVerifiedPushCommitted(wake.recipientAccountHash)
        } else if (shouldTriggerBackgroundGetEntriesSync(wake, preview)) {
            sdkManager.onContentFreePushWake(wake.recipientAccountHash, wake.conversationId)
            val enqueuer = immediateSyncEnqueuerOverride
            if (enqueuer != null) {
                enqueuer(context, wake.conversationId)
            } else {
                MLSSyncWorker.enqueueImmediateSync(context, wake.conversationId)
            }
        } else if (!preview.isDisplayable) {
            // Suppressed Mentions/Muted channel wake: never show a notification or inline-decrypt,
            // only nudge foreground sync if the main app client is already open.
            sdkManager.onContentFreePushWake(wake.recipientAccountHash, wake.conversationId)
        }
    }

    internal suspend fun hasStoredSessionForAccountHash(accountHash: String): Boolean {
        val normalizedTarget = accountHash.trim().lowercase()
        if (normalizedTarget.isEmpty()) return false
        val candidateDids =
            buildSet {
                addAll(gatewaySessionStore.getAllDids())
                sessionManager
                    .getGatewaySession()
                    ?.did
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::add)
                sessionManager
                    .getSession()
                    ?.did
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::add)
            }
        return candidateDids.any { did ->
            val canonical = MlsSdkManager.stripDidFragment(did)
            canonical.isNotBlank() &&
                MlsSdkManager.accountDidHashHex(canonical).equals(normalizedTarget, ignoreCase = true)
        }
    }

    internal fun isRecipientSignedIn(recipientDid: String?): Boolean {
        val target = recipientDid?.trim()?.takeIf { it.isNotBlank() } ?: return true
        val canonicalTarget = MlsSdkManager.stripDidFragment(target)
        val hasGatewaySession =
            !gatewaySessionStore.peekSession(target).isNullOrBlank() ||
                !gatewaySessionStore.peekSession(canonicalTarget).isNullOrBlank()
        val activeGatewayDid = sessionManager.getGatewaySession()?.did
        val matchesActiveGateway =
            !activeGatewayDid.isNullOrBlank() &&
                MlsSdkManager.canonicalDidEquals(activeGatewayDid, canonicalTarget)
        val activeOAuthDid = sessionManager.getSession()?.did
        val matchesActiveOAuth =
            !activeOAuthDid.isNullOrBlank() &&
                MlsSdkManager.canonicalDidEquals(activeOAuthDid, canonicalTarget)
        return hasGatewaySession || matchesActiveGateway || matchesActiveOAuth
    }

    private fun isAppForegrounded(override: Boolean?): Boolean {
        if (override != null) return override
        return try {
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.RESUMED)
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleChatMessagePush(
        data: Map<String, String>,
        context: Context,
        isForegroundedOverride: Boolean?,
    ) {
        val recipientDid = data.firstNonBlank("recipientDid", "did")
        val signedIn = isRecipientSignedIn(recipientDid)
        if (!signedIn) {
            Timber.i("Ignoring chat_message push for signed-out recipient $recipientDid")
        }
        if (!settingsRepository.notifyDirectMessages || !signedIn || isAppForegrounded(isForegroundedOverride)) {
            return
        }

        val convoId = data.firstNonBlank("convoId", "conversationId", "convo_id")
        val messageId = data.firstNonBlank("messageId", "message_id")
        val senderDid = data.firstNonBlank("senderDid", "sender_did")
        val title = data.firstNonBlank("title", "actorLabel") ?: senderDid ?: "Catbird"
        val body = data.firstNonBlank("messageText", "body", "message") ?: "Sent you a message"
        val notificationId = ((convoId ?: messageId ?: title).hashCode() and 0x7fffffff)

        NotificationHelper.showMessageNotification(
            context = context,
            notificationId = notificationId,
            title = title,
            body = body,
            conversationId = convoId,
            isBsky = true,
            messageId = messageId,
        )
    }

    private suspend fun handleSocialPush(
        data: Map<String, String>,
        payload: SocialPushPayload,
        context: Context,
        isForegroundedOverride: Boolean?,
    ) {
        if (!isRecipientSignedIn(payload.recipientDid)) {
            Timber.i("Ignoring social push for signed-out recipient ${payload.recipientDid}")
            return
        }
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
                NotificationReason.LIKE,
                NotificationReason.LIKE_VIA_REPOST,
                -> settingsRepository.notifyLikes
                NotificationReason.REPOST,
                NotificationReason.REPOST_VIA_REPOST,
                -> settingsRepository.notifyReposts
                NotificationReason.FOLLOW -> settingsRepository.notifyFollows
                NotificationReason.MENTION -> settingsRepository.notifyMentions
                NotificationReason.REPLY -> settingsRepository.notifyReplies
                NotificationReason.QUOTE -> settingsRepository.notifyQuotes
                else -> true
            }
        if (!legacyAllowed) return
        if (isAppForegrounded(isForegroundedOverride)) return

        SocialNotificationRenderer.show(context, payload)
    }

    companion object {
        private const val TYPE_CHAT_MESSAGE = "chat_message"
        private const val TYPE_KEY_PACKAGE_LOW = "key_package_replenish_request"
        private const val LEGACY_TYPE_KEY_PACKAGE_LOW = "keyPackageLowInventory"
    }
}

private fun Map<String, String>.firstNonBlank(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { this[it]?.takeIf(String::isNotBlank) }
