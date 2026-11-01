package blue.catbird.mls

import android.content.Context
import blue.catbird.services.notifications.NotificationHelper
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import timber.log.Timber
import java.io.File
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Clean-slate FCM handler invoking Rust `processPushNotification` under a bounded
 * 2-second budget (`I10`), rendering `NotificationCompat.MessagingStyle` rich
 * notifications and degrading cleanly to `"New encrypted message"` on expired
 * tokens, missing DBs, or unlinked JNI in unit tests.
 */
@AndroidEntryPoint
open class CatbirdFirebaseMessagingService : FirebaseMessagingService() {

    @Inject lateinit var keyStoreBridge: AndroidKeyStoreBridge
    @Inject lateinit var sdkManager: MlsSdkManager

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        sdkManager.onNewFcmToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val wake = parsePushWakePayload(message.data) ?: return
        handleMlsPushWake(
            context = applicationContext,
            storageRoot = sdkManager.storageRootPath(),
            keystore = keyStoreBridge,
            transport = sdkManager.pushFetchTransportOrNull(),
            wake = wake,
        )
    }

    companion object {
        private const val GENERIC_FALLBACK_BODY = "New encrypted message"
        private const val DEFAULT_DARWIN_NAME = "blue.catbird.mls.message-decrypted"
        private val pushExecutor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "catbird-mls-fcm").apply { isDaemon = true }
        }

        fun parsePushWakePayload(data: Map<String, String>): PushWakePayload? {
            if (data.isEmpty()) return null
            val kind = data["kind"] ?: data["type"] ?: return null
            if (kind != "chat.entry" && kind != "mls_message" && !data.containsKey("recipient_account_hash")) {
                return null
            }
            val conversationId = data["conversation_id"] ?: data["convo_id"] ?: return null
            val recipientHash = data["recipient_account_hash"] ?: data["account_did_hash"] ?: return null
            val messageId = data["message_id"] ?: "msg-${data["entry_seq"] ?: "0"}"
            val generation = data["generation"]?.toLongOrNull() ?: 0L
            val entrySeq = data["entry_seq"]?.toLongOrNull() ?: data["seq"]?.toLongOrNull() ?: 0L
            val inlineB64 = data["inline_ciphertext"]?.takeIf { it.isNotBlank() }
            val inlineBytes = inlineB64?.let { encoded ->
                runCatching { Base64.getDecoder().decode(encoded) }
                    .recoverCatching { Base64.getUrlDecoder().decode(encoded) }
                    .getOrNull()
            }
            val fetchRequired = data["fetch_required"]?.toBooleanStrictOrNull() ?: (inlineBytes == null)
            return PushWakePayload(
                kind = kind,
                conversationId = conversationId,
                generation = generation,
                entrySeq = entrySeq,
                messageId = messageId,
                recipientAccountHash = recipientHash.trim().lowercase(),
                fetchRequired = fetchRequired,
                senderDid = data["sender_did"]?.takeIf { it.isNotBlank() },
                inlineCiphertext = inlineBytes,
            )
        }

        /**
         * `I10`: Executes `processPushNotification` within [timeoutMs] (default 2s)
         * and never attempts OAuth refresh; any missing/expired token, missing DB,
         * timeout, or JNI link failure returns a generic `"New encrypted message"`
         * preview.
         */
        fun processWakeSafely(
            storageRoot: String,
            keystore: PushKeystore,
            transport: PushFetchTransport?,
            wake: PushWakePayload,
            timeoutMs: Long = 2_000L,
        ): NotificationPreview {
            val dbFile = File(storageRoot, "${wake.recipientAccountHash}.db")
            if (!dbFile.exists()) {
                return genericFallback(wake)
            }
            if (wake.fetchRequired && keystore.loadCachedChatDpopToken(wake.recipientAccountHash) == null) {
                return genericFallback(wake)
            }

            val future = pushExecutor.submit(
                Callable {
                    processPushNotification(
                        storageRoot = storageRoot,
                        accountDidHash = wake.recipientAccountHash,
                        keystore = keystore,
                        transport = transport,
                        wake = wake,
                    )
                }
            )
            return try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (err: Throwable) {
                future.cancel(true)
                Timber.w(err, "FCM push decryption degraded to generic notification (I10)")
                genericFallback(wake)
            }
        }

        fun handleMlsPushWake(
            context: Context,
            storageRoot: String,
            keystore: PushKeystore,
            transport: PushFetchTransport?,
            wake: PushWakePayload,
        ): NotificationPreview {
            val preview = processWakeSafely(
                storageRoot = storageRoot,
                keystore = keystore,
                transport = transport,
                wake = wake,
            )
            val title = preview.groupTitle
                ?: preview.senderDisplayName
                ?: preview.senderDid.takeIf { it.isNotBlank() }
                ?: "Catbird"
            val notificationId = (preview.conversationId.hashCode() and 0x7fffffff)
            NotificationHelper.showMessageNotification(
                context = context,
                notificationId = notificationId,
                title = title,
                body = preview.body,
                conversationId = preview.conversationId,
                isBsky = false,
                messageId = preview.messageId,
            )
            return preview
        }

        private fun genericFallback(wake: PushWakePayload): NotificationPreview = NotificationPreview(
            messageId = wake.messageId,
            conversationId = wake.conversationId,
            senderDid = wake.senderDid ?: "",
            senderDisplayName = null,
            groupTitle = null,
            body = GENERIC_FALLBACK_BODY,
            epoch = 0L,
            seq = wake.entrySeq,
            fromCache = false,
            fallbackGeneric = true,
            darwinNotificationName = DEFAULT_DARWIN_NAME,
        )
    }
}
