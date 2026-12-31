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
import java.util.Locale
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

    protected fun parseAccountWake(data: Map<String, String>): PushWakePayload? =
        parsePushWakePayload(
            data = data,
            sealedWakeKeyForKid = keyStoreBridge::loadPushWakeKeyForKid,
            hasPushWakeKeyForAccountHash = keyStoreBridge::hasPushWakeKey,
        )

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val wake = parseAccountWake(message.data) ?: return
        val preview =
            handleMlsPushWake(
                context = applicationContext,
                storageRoot = sdkManager.storageRootPath(),
                keystore = keyStoreBridge,
                transport = sdkManager.pushFetchTransportOrNull(),
                wake = wake,
                recipientAccountDid =
                    keyStoreBridge.loadAccountDidForHash(wake.recipientAccountHash)
                        ?: sdkManager.currentDidOrNull(),
            )
        if (!isDeviceAddedWakeKind(wake.kind) && shouldTriggerBackgroundGetEntriesSync(wake, preview)) {
            sdkManager.onContentFreePushWake(wake.recipientAccountHash, wake.conversationId)
            blue.catbird.workers.MLSSyncWorker
                .enqueueImmediateSync(applicationContext, wake.conversationId)
        }
    }

    sealed class PushNotificationDecision(
        val effectivePreview: NotificationPreview,
    ) {
        class SuppressOwnSibling(
            preview: NotificationPreview,
        ) : PushNotificationDecision(preview)

        /**
         * Suppressed silently because `NotificationPreview.isDisplayable == false`
         * (e.g. channel push mode `Mentions` or `Muted` under `7A`, or silent control frame).
         */
        class SuppressNonDisplayable(
            preview: NotificationPreview,
        ) : PushNotificationDecision(preview)

        class ShowRich(
            preview: NotificationPreview,
        ) : PushNotificationDecision(preview)

        class ShowGenericFallback(
            preview: NotificationPreview,
        ) : PushNotificationDecision(preview)

        class ShowDeviceAddedAlert(
            preview: NotificationPreview,
        ) : PushNotificationDecision(preview)
    }

    companion object {
        private const val GENERIC_FALLBACK_BODY = "New encrypted message"
        const val CONTENT_FREE_CHANNEL_BODY = "New channel message"
        const val DEVICE_ADDED_NOTIFICATION_TITLE = "New device on your account"
        const val DEVICE_ADDED_NOTIFICATION_BODY =
            "A device just signed in to your encrypted chats. If it isn't yours, open Catbird to remove it."
        private const val DEFAULT_DARWIN_NAME = "blue.catbird.mls.message-decrypted"
        private val DEVICE_ADDED_WAKE_KINDS =
            setOf("deviceadded", "device_added", "device-added", "mls_device_added")
        private val FLAT_MESSAGE_WAKE_KINDS =
            setOf(
                "chat.entry",
                "mls_message",
                "application",
                "applicationmessage",
                "application_message",
                "controltransition",
                "control_transition",
                "groupjoinfulfillmentneeded",
                "group_join_fulfillment_needed",
            )
        private val ACCOUNT_HASH_HEX_REGEX = Regex("^[0-9a-f]{64}$")

        fun isDeviceAddedWakeKind(kind: String?): Boolean {
            val normalized = kind?.trim()?.lowercase(Locale.ROOT) ?: return false
            return normalized in DEVICE_ADDED_WAKE_KINDS
        }

        /**
         * Returns `true` when an FCM wake omits inline ciphertext (`Spec §6.2 #7` content-free
         * wake for channels `> 100` active leaves or `I12` oversized payloads).
         */
        fun isContentFreeWake(wake: PushWakePayload): Boolean =
            !isDeviceAddedWakeKind(wake.kind) &&
                wake.inlineCiphertext == null &&
                wake.fetchRequired

        /**
         * Returns `true` when a processed push wake did not durably decrypt & commit inline and
         * should trigger foreground/background `getEntries` sync in the main app process.
         */
        fun shouldTriggerBackgroundGetEntriesSync(
            wake: PushWakePayload,
            preview: NotificationPreview,
        ): Boolean =
            !isDeviceAddedWakeKind(wake.kind) &&
                preview.isDisplayable &&
                (isContentFreeWake(wake) || preview.fallbackGeneric || !preview.receiptVerified)

        private val wakeJson = Json { ignoreUnknownKeys = true }
        private val pushExecutor =
            Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "catbird-mls-fcm").apply { isDaemon = true }
            }

        internal fun normalizeValidatedAccountHash(raw: String?): String? {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return normalized.takeIf { ACCOUNT_HASH_HEX_REGEX.matches(it) }
        }

        internal fun resolveConfinedAccountDbFile(
            storageRoot: String,
            recipientAccountHash: String,
        ): File? {
            val validHash = normalizeValidatedAccountHash(recipientAccountHash) ?: return null
            if (storageRoot.isBlank()) return null
            val rootDir = runCatching { File(storageRoot).canonicalFile }.getOrNull() ?: return null
            val candidate = runCatching { File(rootDir, "$validHash.db").canonicalFile }.getOrNull() ?: return null
            if (candidate.parentFile != rootDir) return null
            return candidate
        }

        /**
         * Parses an FCM data map into a wake. [sealedWakeKeyForKid] resolves the
         * `kid` of a sealed wake (version 2) to the account and `pushKey` stored
         * at registration; without it, or for an unknown `kid` or a wake that
         * fails to open, a version 2 payload is treated like any unparseable one.
         *
         * When [hasPushWakeKeyForAccountHash] reports that an account has a
         * registered sealed-wake `pushKey`, unsealed version 1 wakes targeting
         * that account hash are dropped to prevent relay downgrade attacks.
         */
        fun parsePushWakePayload(
            data: Map<String, String>,
            sealedWakeKeyForKid: ((String) -> AndroidKeyStoreBridge.PushWakeKey?)? = null,
            hasPushWakeKeyForAccountHash: ((String) -> Boolean)? = null,
        ): PushWakePayload? {
            if (data.isEmpty()) return null
            val nestedJsonStr =
                data["catbird"]?.takeIf { it.isNotBlank() }
                    ?: data["payload"]?.takeIf { it.isNotBlank() }
            if (nestedJsonStr != null) {
                val obj =
                    runCatching { wakeJson.parseToJsonElement(nestedJsonStr).jsonObject }.getOrNull()
                        ?: return null
                if (SealedWakeEnvelope.isVersion2(obj)) {
                    return openSealedWakeObject(obj, sealedWakeKeyForKid)
                }
                return parseNestedWakeObject(obj, hasPushWakeKeyForAccountHash)
            }

            val kind = data["wakeKind"] ?: data["wake_kind"] ?: data["kind"] ?: data["type"] ?: return null
            val isDeviceAdded = isDeviceAddedWakeKind(kind)
            val isKnownWakeKind = kind.trim().lowercase(Locale.ROOT) in FLAT_MESSAGE_WAKE_KINDS || isDeviceAdded
            val hasHash =
                data.containsKey("recipientAccountHash") ||
                    data.containsKey("recipient_account_hash") ||
                    data.containsKey("account_did_hash")
            if (!isKnownWakeKind && !hasHash) {
                return null
            }
            val conversationId: String =
                data["conversationId"]
                    ?: data["conversation_id"]
                    ?: data["convo_id"]
                    ?: (if (isDeviceAdded) data["deviceId"] ?: data["device_id"] else null)
                    ?: return null
            val rawRecipientHash =
                data["recipientAccountHash"]
                    ?: data["recipient_account_hash"]
                    ?: data["account_did_hash"]
                    ?: return null
            val recipientHash = normalizeValidatedAccountHash(rawRecipientHash) ?: return null
            if (hasPushWakeKeyForAccountHash?.invoke(recipientHash) == true) {
                Timber.w("Dropping unsealed v1 flat FCM wake for account with registered sealed pushKey")
                return null
            }
            return buildFlatWakePayload(data, kind, conversationId, recipientHash)
        }

        private fun buildFlatWakePayload(
            data: Map<String, String>,
            kind: String,
            conversationId: String,
            recipientHash: String,
        ): PushWakePayload {
            val entrySeq =
                data["entrySeq"]?.toLongOrNull()
                    ?: data["entry_seq"]?.toLongOrNull()
                    ?: data["seq"]?.toLongOrNull()
                    ?: 0L
            val messageId = data["messageId"] ?: data["message_id"] ?: "msg-$entrySeq"
            val generation = data["generation"]?.toLongOrNull() ?: 0L
            val inlineB64 =
                (data["ciphertext"] ?: data["inlineCiphertext"] ?: data["inline_ciphertext"])
                    ?.takeIf { it.isNotBlank() }
            val inlineBytes = inlineB64?.let(::decodeFlexibleBase64)
            val fetchRequired =
                (data["fetchRequired"] ?: data["fetch_required"])?.toBooleanStrictOrNull()
                    ?: (inlineBytes == null)
            return PushWakePayload(
                kind = kind,
                conversationId = conversationId,
                generation = generation,
                entrySeq = entrySeq,
                messageId = messageId,
                recipientAccountHash = recipientHash,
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
            val opened =
                SealedWakeEnvelope.open(SealedWakeEnvelope.deriveKeys(stored.pushKey), obj)
                    ?: return null
            if (opened.wakeKind.isBlank()) return null
            val isDeviceAdded = isDeviceAddedWakeKind(opened.wakeKind)
            val resolvedConversationId =
                opened.conversationId.takeIf { it.isNotBlank() }
                    ?: if (isDeviceAdded) "device-added" else return null
            val accountHash =
                normalizeValidatedAccountHash(
                    MlsSdkManager.accountDidHashHex(
                        MlsSdkManager.stripDidFragment(stored.accountDid),
                    ),
                ) ?: return null
            return PushWakePayload(
                kind = opened.wakeKind,
                conversationId = resolvedConversationId,
                generation = opened.generation,
                entrySeq = opened.seq,
                messageId = "msg-${opened.seq}",
                recipientAccountHash = accountHash,
                fetchRequired = opened.fetchRequired,
                senderDid = null,
                inlineCiphertext = opened.ciphertext,
            )
        }

        private fun parseNestedWakeObject(
            obj: JsonObject,
            hasPushWakeKeyForAccountHash: ((String) -> Boolean)?,
        ): PushWakePayload? {
            val kind =
                (obj["wakeKind"] ?: obj["wake_kind"] ?: obj["kind"] ?: obj["type"])
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: "application"
            val isDeviceAdded = isDeviceAddedWakeKind(kind)
            val conversationId =
                (
                    obj["conversationId"]
                        ?: obj["conversation_id"]
                        ?: obj["convo_id"]
                        ?: if (isDeviceAdded) obj["deviceId"] ?: obj["device_id"] else null
                )?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: return null
            val rawRecipientHash =
                (obj["recipientAccountHash"] ?: obj["recipient_account_hash"] ?: obj["account_did_hash"])
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: return null
            val recipientHash = normalizeValidatedAccountHash(rawRecipientHash) ?: return null
            if (hasPushWakeKeyForAccountHash?.invoke(recipientHash) == true) {
                Timber.w("Dropping unsealed v1 nested FCM wake for account with registered sealed pushKey")
                return null
            }
            val generation = obj["generation"]?.jsonPrimitive?.longOrNull ?: 0L
            val entrySeq = (obj["entrySeq"] ?: obj["entry_seq"] ?: obj["seq"])?.jsonPrimitive?.longOrNull ?: 0L
            val messageId =
                (obj["messageId"] ?: obj["message_id"])
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: "msg-$entrySeq"
            val senderDid =
                (obj["senderDid"] ?: obj["sender_did"])
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
            val inlineB64 =
                (obj["ciphertext"] ?: obj["inlineCiphertext"] ?: obj["inline_ciphertext"])
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
            val inlineBytes = inlineB64?.let(::decodeFlexibleBase64)
            val fetchRequired =
                (obj["fetchRequired"] ?: obj["fetch_required"])?.jsonPrimitive?.booleanOrNull
                    ?: (inlineBytes == null)
            return PushWakePayload(
                kind = kind,
                conversationId = conversationId,
                generation = generation,
                entrySeq = entrySeq,
                messageId = messageId,
                recipientAccountHash = recipientHash,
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
         * `I10` + `Spec §6.2 #7`: Executes `processPushNotification` within [timeoutMs] (default 2s)
         * and never attempts OAuth refresh.
         *
         * Always invokes Rust Phase 1 read-only SQLite preflight when the confined account DB
         * exists (even when a cached `chat-dpop` token is absent) so `Mentions`/`Muted` channel
         * wakes suppress cleanly (`isDisplayable == false`) and `> 100`-leaf channels return a
         * content-free fallback without touching the network or loading the ratchet tree.
         */
        fun processWakeSafely(
            storageRoot: String,
            keystore: PushKeystore,
            transport: PushFetchTransport?,
            wake: PushWakePayload,
            timeoutMs: Long = 2_000L,
            pushProcessor: ((String, String, PushKeystore, PushFetchTransport?, PushWakePayload) -> NotificationPreview)? = null,
        ): NotificationPreview {
            val isDeviceAdded = isDeviceAddedWakeKind(wake.kind)
            val validHash =
                normalizeValidatedAccountHash(wake.recipientAccountHash)
                    ?: return if (isDeviceAdded) deviceAddedPreview(wake) else genericFallback(wake)
            val dbFile = resolveConfinedAccountDbFile(storageRoot, validHash)
            if (dbFile == null || !dbFile.exists()) {
                return if (isDeviceAdded) deviceAddedPreview(wake) else genericFallback(wake)
            }
            val safeWake =
                if (wake.recipientAccountHash == validHash) {
                    wake
                } else {
                    wake.copy(recipientAccountHash = validHash)
                }

            val hasCachedToken =
                isDeviceAdded || keystore.loadCachedChatDpopToken(validHash) != null
            val effectiveTransport = if (hasCachedToken) transport else null
            val fetch =
                if (keystore is AndroidKeyStoreBridge && effectiveTransport != null) {
                    object : PushFetchTransport by effectiveTransport {
                        override fun fetchMissingEntries(
                            canonicalQuery: String,
                            readHeaders: List<PlatformHttpHeader>,
                            chatDpopToken: String,
                        ): PushFetchBundle {
                            if (!keystore.consumePushReadToken(validHash, chatDpopToken)) {
                                return PushFetchBundle(emptyList(), null, emptyList())
                            }
                            return effectiveTransport.fetchMissingEntries(canonicalQuery, readHeaders, chatDpopToken)
                        }
                    }
                } else {
                    effectiveTransport
                }

            val future =
                pushExecutor.submit(
                    Callable {
                        if (pushProcessor != null) {
                            pushProcessor(storageRoot, validHash, keystore, fetch, safeWake)
                        } else {
                            processPushNotification(
                                storageRoot = storageRoot,
                                accountDidHash = validHash,
                                keystore = keystore,
                                transport = fetch,
                                wake = safeWake,
                            )
                        }
                    },
                )
            return try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (err: Throwable) {
                future.cancel(true)
                if (isDeviceAdded) {
                    Timber.w(err, "FCM deviceAdded wake fell back to native security alert copy")
                    deviceAddedPreview(wake)
                } else {
                    Timber.w(err, "FCM push decryption degraded to generic notification (I10)")
                    genericFallback(wake)
                }
            }
        }

        fun handleMlsPushWake(
            context: Context,
            storageRoot: String,
            keystore: PushKeystore,
            transport: PushFetchTransport?,
            wake: PushWakePayload,
            recipientAccountDid: String? =
                (keystore as? AndroidKeyStoreBridge)
                    ?.loadAccountDidForHash(wake.recipientAccountHash),
            receiptVerifiedOverride: Boolean? = null,
            pushProcessor: ((String, String, PushKeystore, PushFetchTransport?, PushWakePayload) -> NotificationPreview)? = null,
        ): NotificationPreview {
            val rawPreview =
                processWakeSafely(
                    storageRoot = storageRoot,
                    keystore = keystore,
                    transport = transport,
                    wake = wake,
                    pushProcessor = pushProcessor,
                )
            val decision =
                evaluatePushNotificationDecision(
                    preview = rawPreview,
                    wake = wake,
                    storageRoot = storageRoot,
                    recipientAccountDid = recipientAccountDid,
                    receiptVerifiedOverride = receiptVerifiedOverride,
                )
            val preview = decision.effectivePreview
            when (decision) {
                is PushNotificationDecision.SuppressOwnSibling -> {
                    Timber.d(
                        "Suppressed FCM alert/sound for verified own-sibling message %s in %s",
                        preview.messageId,
                        preview.conversationId,
                    )
                }
                is PushNotificationDecision.SuppressNonDisplayable -> {
                    Timber.d(
                        "Suppressed non-displayable FCM wake (channel mode or control frame) %s in %s",
                        preview.messageId,
                        preview.conversationId,
                    )
                }
                is PushNotificationDecision.ShowDeviceAddedAlert -> {
                    val alertTitle = preview.groupTitle?.takeIf { it.isNotBlank() } ?: DEVICE_ADDED_NOTIFICATION_TITLE
                    val alertBody = preview.body.takeIf { it.isNotBlank() } ?: DEVICE_ADDED_NOTIFICATION_BODY
                    val notificationId = (("device-added:${preview.conversationId}").hashCode() and 0x7fffffff)
                    NotificationHelper.showDeviceSecurityNotification(
                        context = context,
                        notificationId = notificationId,
                        title = alertTitle,
                        body = alertBody,
                        recipientAccountDid = recipientAccountDid,
                    )
                }
                is PushNotificationDecision.ShowRich,
                is PushNotificationDecision.ShowGenericFallback,
                -> showMessagePreviewNotification(context, preview)
            }
            return preview
        }

        private fun showMessagePreviewNotification(
            context: Context,
            preview: NotificationPreview,
        ) {
            val title =
                if (preview.fallbackGeneric) {
                    if (preview.body == CONTENT_FREE_CHANNEL_BODY) {
                        preview.groupTitle?.takeIf { it.isNotBlank() } ?: "Catbird"
                    } else {
                        "Catbird"
                    }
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
        }

        /**
         * Determines whether a push wake should be silently suppressed (`isDisplayable == false`
         * for `Mentions`/`Muted` channel wakes or silent control frames, or own-sibling sender
         * ONLY after durable SQLite commit + verified sequencer receipt), rendered richly, shown
         * as a high-priority `deviceAdded` security alert, or degraded fail-closed to a generic /
         * content-free notification.
         */
        fun evaluatePushNotificationDecision(
            preview: NotificationPreview,
            wake: PushWakePayload,
            storageRoot: String,
            recipientAccountDid: String?,
            receiptVerifiedOverride: Boolean? = null,
        ): PushNotificationDecision {
            if (isDeviceAddedWakeKind(wake.kind)) {
                val effective =
                    if (preview.fallbackGeneric || preview.body.isBlank() || preview.body == GENERIC_FALLBACK_BODY) {
                        deviceAddedPreview(wake)
                    } else {
                        preview
                    }
                return PushNotificationDecision.ShowDeviceAddedAlert(effective)
            }
            if (!preview.isDisplayable) {
                return PushNotificationDecision.SuppressNonDisplayable(preview)
            }
            if (preview.fallbackGeneric) {
                return PushNotificationDecision.ShowGenericFallback(preview)
            }
            val dbCommitted = resolveConfinedAccountDbFile(storageRoot, wake.recipientAccountHash)?.exists() == true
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
            return preview.receiptVerified
        }

        private fun isOwnSiblingSender(
            preview: NotificationPreview,
            recipientAccountDid: String?,
        ): Boolean {
            if (preview.isOwnSiblingSender) return true
            val sender = preview.senderDid.trim()
            val recipient = recipientAccountDid?.trim().orEmpty()
            return sender.isNotEmpty() &&
                recipient.isNotEmpty() &&
                MlsSdkManager.canonicalDidEquals(sender, recipient)
        }

        private fun deviceAddedPreview(wake: PushWakePayload): NotificationPreview =
            NotificationPreview(
                messageId =
                    wake.messageId.takeIf { it.isNotBlank() }
                        ?: "device-added-${wake.conversationId.trim()}",
                conversationId = wake.conversationId,
                senderDid = wake.senderDid ?: "",
                senderDisplayName = null,
                groupTitle = DEVICE_ADDED_NOTIFICATION_TITLE,
                body = DEVICE_ADDED_NOTIFICATION_BODY,
                epoch = 0L,
                seq = wake.entrySeq,
                fromCache = false,
                fallbackGeneric = false,
                darwinNotificationName = DEFAULT_DARWIN_NAME,
                receiptVerified = false,
                isOwnSiblingSender = false,
            )

        private fun genericFallback(wake: PushWakePayload): NotificationPreview =
            NotificationPreview(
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
                receiptVerified = false,
                isOwnSiblingSender = false,
            )
    }
}
