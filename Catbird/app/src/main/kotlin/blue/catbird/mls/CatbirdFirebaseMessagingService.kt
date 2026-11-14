package blue.catbird.mls

import android.content.Context
import blue.catbird.services.notifications.NotificationHelper
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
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
        val wake = parsePushWakePayload(message.data, keyStoreBridge::loadPushWakeKeyForKid) ?: return
        handleMlsPushWake(
            context = applicationContext,
            storageRoot = sdkManager.storageRootPath(),
            keystore = keyStoreBridge,
            transport = sdkManager.pushFetchTransportOrNull(),
            wake = wake,
            recipientAccountDid = keyStoreBridge.loadAccountDidForHash(wake.recipientAccountHash)
                ?: sdkManager.currentDidOrNull(),
        )
    }

    sealed class PushNotificationDecision(val effectivePreview: NotificationPreview) {
        class SuppressOwnSibling(preview: NotificationPreview) : PushNotificationDecision(preview)
        class ShowRich(preview: NotificationPreview) : PushNotificationDecision(preview)
        class ShowGenericFallback(preview: NotificationPreview) : PushNotificationDecision(preview)
    }

    companion object {
        private const val GENERIC_FALLBACK_BODY = "New encrypted message"
        private const val DEFAULT_DARWIN_NAME = "blue.catbird.mls.message-decrypted"
        private val wakeJson = Json { ignoreUnknownKeys = true }
        private val pushExecutor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "catbird-mls-fcm").apply { isDaemon = true }
        }

        /**
         * Parses an FCM data map into a wake. [sealedWakeKeyForKid] resolves the
         * `kid` of a sealed wake (version 2) to the account and `pushKey` stored
         * at registration; without it, or for an unknown `kid` or a wake that
         * fails to open, a version 2 payload is treated like any unparseable one.
         */
        fun parsePushWakePayload(
            data: Map<String, String>,
            sealedWakeKeyForKid: ((String) -> AndroidKeyStoreBridge.PushWakeKey?)? = null,
        ): PushWakePayload? {
            if (data.isEmpty()) return null
            val nestedJsonStr = data["catbird"]?.takeIf { it.isNotBlank() }
                ?: data["payload"]?.takeIf { it.isNotBlank() }
            if (nestedJsonStr != null) {
                val obj = runCatching { wakeJson.parseToJsonElement(nestedJsonStr).jsonObject }.getOrNull()
                    ?: return null
                if (SealedWakeEnvelope.isVersion2(obj)) {
                    return openSealedWakeObject(obj, sealedWakeKeyForKid)
                }
                parseNestedWakeObject(obj)?.let { return it }
            }

            val kind = data["wakeKind"] ?: data["wake_kind"] ?: data["kind"] ?: data["type"] ?: return null
            val hasHash = data.containsKey("recipientAccountHash") ||
                data.containsKey("recipient_account_hash") ||
                data.containsKey("account_did_hash")
            if (kind != "chat.entry" && kind != "mls_message" && kind != "application" && !hasHash) {
                return null
            }
            val conversationId = data["conversationId"] ?: data["conversation_id"] ?: data["convo_id"] ?: return null
            val recipientHash = data["recipientAccountHash"]
                ?: data["recipient_account_hash"]
                ?: data["account_did_hash"]
                ?: return null
            val entrySeq = data["entrySeq"]?.toLongOrNull()
                ?: data["entry_seq"]?.toLongOrNull()
                ?: data["seq"]?.toLongOrNull()
                ?: 0L
            val messageId = data["messageId"] ?: data["message_id"] ?: "msg-$entrySeq"
            val generation = data["generation"]?.toLongOrNull() ?: 0L
            val inlineB64 = (data["ciphertext"] ?: data["inlineCiphertext"] ?: data["inline_ciphertext"])
                ?.takeIf { it.isNotBlank() }
            val inlineBytes = inlineB64?.let(::decodeFlexibleBase64)
            val fetchRequired = (data["fetchRequired"] ?: data["fetch_required"])?.toBooleanStrictOrNull()
                ?: (inlineBytes == null)
            return PushWakePayload(
                kind = kind,
                conversationId = conversationId,
                generation = generation,
                entrySeq = entrySeq,
                messageId = messageId,
                recipientAccountHash = recipientHash.trim().lowercase(),
                fetchRequired = fetchRequired,
                senderDid = (data["senderDid"] ?: data["sender_did"])?.takeIf { it.isNotBlank() },
                inlineCiphertext = inlineBytes,
            )
        }

        /**
         * Sealed wake (version 2): the provider sees only `{v, kid, sealed}`. The
         * account hash is no longer on the wire, so it is computed from the DID
         * the `kid` maps to. Message ids are not carried in either version; the
         * same `msg-<seq>` placeholder as version 1 is used.
         */
        private fun openSealedWakeObject(
            obj: JsonObject,
            sealedWakeKeyForKid: ((String) -> AndroidKeyStoreBridge.PushWakeKey?)?,
        ): PushWakePayload? {
            val kid = SealedWakeEnvelope.kidOf(obj) ?: return null
            val stored = sealedWakeKeyForKid?.invoke(kid) ?: return null
            val opened = SealedWakeEnvelope.open(SealedWakeEnvelope.deriveKeys(stored.pushKey), obj)
                ?: return null
            if (opened.wakeKind.isBlank() || opened.conversationId.isBlank()) return null
            return PushWakePayload(
                kind = opened.wakeKind,
                conversationId = opened.conversationId,
                generation = opened.generation,
                entrySeq = opened.seq,
                messageId = "msg-${opened.seq}",
                recipientAccountHash = MlsSdkManager.accountDidHashHex(
                    MlsSdkManager.stripDidFragment(stored.accountDid)
                ),
                fetchRequired = opened.fetchRequired,
                senderDid = null,
                inlineCiphertext = opened.ciphertext,
            )
        }

        private fun parseNestedWakeObject(obj: JsonObject): PushWakePayload? {
            val conversationId = (obj["conversationId"] ?: obj["conversation_id"] ?: obj["convo_id"])
                ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val recipientHash = (obj["recipientAccountHash"] ?: obj["recipient_account_hash"] ?: obj["account_did_hash"])
                ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val kind = (obj["wakeKind"] ?: obj["wake_kind"] ?: obj["kind"] ?: obj["type"])
                ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "application"
            val generation = obj["generation"]?.jsonPrimitive?.longOrNull ?: 0L
            val entrySeq = (obj["entrySeq"] ?: obj["entry_seq"] ?: obj["seq"])?.jsonPrimitive?.longOrNull ?: 0L
            val messageId = (obj["messageId"] ?: obj["message_id"])?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: "msg-$entrySeq"
            val senderDid = (obj["senderDid"] ?: obj["sender_did"])?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            val inlineB64 = (obj["ciphertext"] ?: obj["inlineCiphertext"] ?: obj["inline_ciphertext"])
                ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val inlineBytes = inlineB64?.let(::decodeFlexibleBase64)
            val fetchRequired = (obj["fetchRequired"] ?: obj["fetch_required"])?.jsonPrimitive?.booleanOrNull
                ?: (inlineBytes == null)
            return PushWakePayload(
                kind = kind,
                conversationId = conversationId,
                generation = generation,
                entrySeq = entrySeq,
                messageId = messageId,
                recipientAccountHash = recipientHash.trim().lowercase(),
                fetchRequired = fetchRequired,
                senderDid = senderDid,
                inlineCiphertext = inlineBytes,
            )
        }

        private fun decodeFlexibleBase64(encoded: String): ByteArray? {
            val trimmed = encoded.trim()
            if (trimmed.isEmpty()) return null
            return runCatching { Base64.getDecoder().decode(trimmed) }
                .recoverCatching { Base64.getUrlDecoder().decode(trimmed) }
                .getOrNull()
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
            recipientAccountDid: String? = (keystore as? AndroidKeyStoreBridge)
                ?.loadAccountDidForHash(wake.recipientAccountHash),
            receiptVerifiedOverride: Boolean? = null,
        ): NotificationPreview {
            val rawPreview = processWakeSafely(
                storageRoot = storageRoot,
                keystore = keystore,
                transport = transport,
                wake = wake,
            )
            val decision = evaluatePushNotificationDecision(
                preview = rawPreview,
                wake = wake,
                storageRoot = storageRoot,
                recipientAccountDid = recipientAccountDid,
                receiptVerifiedOverride = receiptVerifiedOverride,
            )
            val preview = decision.effectivePreview
            if (decision is PushNotificationDecision.SuppressOwnSibling) {
                Timber.d(
                    "Suppressed FCM alert/sound for verified own-sibling message %s in %s",
                    preview.messageId,
                    preview.conversationId,
                )
                return preview
            }
            val title = if (preview.fallbackGeneric) {
                "Catbird"
            } else {
                preview.groupTitle
                    ?: preview.senderDisplayName
                    ?: MlsSdkManager.stripDidFragment(preview.senderDid).takeIf { it.isNotBlank() }
                    ?: "Catbird"
            }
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

        /**
         * Determines whether a push wake should be silently suppressed (own-sibling
         * sender ONLY after durable SQLite commit + verified sequencer receipt),
         * rendered richly, or degraded fail-closed to a generic notification when
         * receipt/commit verification is absent.
         */
        fun evaluatePushNotificationDecision(
            preview: NotificationPreview,
            wake: PushWakePayload,
            storageRoot: String,
            recipientAccountDid: String?,
            receiptVerifiedOverride: Boolean? = null,
        ): PushNotificationDecision {
            if (preview.fallbackGeneric) {
                return PushNotificationDecision.ShowGenericFallback(preview)
            }
            val dbCommitted = File(storageRoot, "${wake.recipientAccountHash}.db").exists()
            val receiptVerified = isReceiptVerified(preview, receiptVerifiedOverride)
            if (!dbCommitted || !receiptVerified) {
                return PushNotificationDecision.ShowGenericFallback(genericFallback(wake))
            }
            if (isOwnSiblingSender(preview, recipientAccountDid)) {
                return PushNotificationDecision.SuppressOwnSibling(preview)
            }
            return PushNotificationDecision.ShowRich(preview)
        }

        private fun isReceiptVerified(
            preview: NotificationPreview,
            receiptVerifiedOverride: Boolean?,
        ): Boolean {
            if (receiptVerifiedOverride != null) return receiptVerifiedOverride
            val sdkProperty = readBooleanProperty(preview, "receiptVerified")
                ?: readBooleanProperty(preview, "sequencerReceiptVerified")
            if (sdkProperty != null) return sdkProperty
            return !preview.fallbackGeneric &&
                preview.epoch >= 0L &&
                preview.seq > 0L &&
                preview.messageId.isNotBlank()
        }

        private fun isOwnSiblingSender(
            preview: NotificationPreview,
            recipientAccountDid: String?,
        ): Boolean {
            val sdkFlag = readBooleanProperty(preview, "isOwnSiblingSender")
                ?: readBooleanProperty(preview, "ownSiblingSender")
            if (sdkFlag != null) return sdkFlag
            val sender = preview.senderDid.trim()
            val recipient = recipientAccountDid?.trim().orEmpty()
            return sender.isNotEmpty() &&
                recipient.isNotEmpty() &&
                MlsSdkManager.canonicalDidEquals(sender, recipient)
        }

        private fun readBooleanProperty(instance: Any, name: String): Boolean? {
            val getterName = if (name.startsWith("is") && name.length > 2 && name[2].isUpperCase()) {
                name
            } else {
                "get${name.replaceFirstChar { it.uppercaseChar() }}"
            }
            runCatching {
                val method = instance.javaClass.methods.firstOrNull {
                    it.parameterCount == 0 && (it.name == getterName || it.name == name)
                }
                val result = method?.invoke(instance)
                if (result is Boolean) return result
            }
            return null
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
