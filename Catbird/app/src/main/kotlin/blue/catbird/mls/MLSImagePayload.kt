package blue.catbird.mls

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val DEFAULT_MLS_AUDIO_CONTENT_TYPE = "audio/ogg; codecs=opus"
private const val GROUP_INVITATION_AUTHORITY_DID = "did:web:chat.catbird.blue"
private const val MIN_BARE_DID_UTF8_BYTES = 12
private const val MAX_BARE_DID_UTF8_BYTES = 261

internal val DISPLAYABLE_MLS_MESSAGE_TYPES: Set<String> =
    setOf("text", "audio", "image", "system")

@Serializable
data class MLSMessagePayload(
    val version: Int = 1,
    val messageType: String = "text",
    val text: String,
    val embed: MLSImageEmbedWrapper? = null,
    /**
     * Optional reply target. Present on `messageType == "text"` when this
     * message is a reply to a prior message in the same conversation.
     * Cross-platform wire schema: see `docs/MLS_CHAT_REPLY_SCHEMA.md`.
     * Tolerant decode: absent / unknown -> plain message (never throws).
     */
    val replyTo: MLSReplyRef? = null,
)

/**
 * Reply target for an E2EE chat message. Single-level (a reply's parent is
 * never itself resolved as a reply). `messageId` is the MLS message id of the
 * message being replied to. camelCase on the wire, mirroring
 * `chat.bsky.convo.defs#replyRef` and the edit/delete/reaction target
 * conventions. See `docs/MLS_CHAT_REPLY_SCHEMA.md`.
 */
@Serializable
data class MLSReplyRef(
    val messageId: String,
)

@Serializable
data class MLSImageEmbedWrapper(
    val type: String = "image",
    val data: MLSImageEmbedData,
)

@Serializable
data class MLSImageEmbedData(
    @SerialName("blob_id") val blobId: String,
    val key: String,
    val iv: String,
    val sha256: String,
    @SerialName("content_type") val contentType: String,
    val size: Int,
    val width: Int,
    val height: Int,
    @SerialName("alt_text") val altText: String? = null,
    val blurhash: String? = null,
)

/**
 * Encrypted voice message attachment matching iOS `MLSAudioEmbed` and Rust `catbird-mls`
 * (`snake_case` JSON inside `embed.type == "audio"`).
 */
@Serializable
data class MLSAudioEmbedData(
    @SerialName("blob_id") val blobId: String,
    val key: String,
    val iv: String,
    val sha256: String,
    @SerialName("content_type") val contentType: String = DEFAULT_MLS_AUDIO_CONTENT_TYPE,
    val size: Long = 0L,
    @SerialName("duration_ms") val durationMs: Long = 0L,
    val waveform: List<Float> = emptyList(),
    val transcript: String? = null,
)

/**
 * Link / URL preview attachment matching iOS `MLSLinkEmbed`.
 */
@Serializable
data class MLSLinkEmbedData(
    val url: String,
    val title: String? = null,
    val description: String? = null,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    val domain: String? = null,
) {
    val displayDomain: String
        get() =
            domain?.trim()?.takeIf { it.isNotEmpty() }
                ?: MlsPayloadValidators.extractUrlHost(url)
                ?: url
}

/**
 * Animated GIF attachment matching iOS `MLSGIFEmbed`.
 */
@Serializable
data class MLSGifEmbedData(
    @SerialName("tenor_url") val tenorUrl: String,
    @SerialName("mp4_url") val mp4Url: String,
    val title: String? = null,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
) {
    val primaryUrl: String?
        get() = tenorUrl.takeIf { it.isNotBlank() } ?: mp4Url.takeIf { it.isNotBlank() }
}

/**
 * Image thumbnail attached to an [MLSPostEmbedData], matching iOS `MLSPostImage`.
 */
@Serializable
data class MLSPostImageEmbedData(
    val thumb: String,
    val fullsize: String? = null,
    val alt: String? = null,
)

/**
 * Shared Bluesky post embed matching iOS `MLSPostEmbed`.
 */
@Serializable
data class MLSPostEmbedData(
    val uri: String,
    val cid: String? = null,
    @SerialName("author_did") val authorDid: String,
    @SerialName("author_handle") val authorHandle: String? = null,
    @SerialName("author_display_name") val authorDisplayName: String? = null,
    @SerialName("author_avatar") val authorAvatar: String? = null,
    val text: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("like_count") val likeCount: Int? = null,
    @SerialName("reply_count") val replyCount: Int? = null,
    @SerialName("repost_count") val repostCount: Int? = null,
    val images: List<MLSPostImageEmbedData> = emptyList(),
)

/**
 * Navigation-only reference to an independently signed live group invitation,
 * matching iOS `MLSGroupInvitationReference`. Rendering or tapping this value
 * never auto-accepts the invitation.
 */
@Serializable
data class MLSGroupInvitationEmbedData(
    val authorityDid: String,
    val conversationId: String,
    val invitationTransitionId: String,
    val invitedByDid: String,
    val invitedByDeviceId: String,
    val recipientDid: String,
)

/**
 * Non-display protocol/control messages carried over MLS application payloads,
 * matching iOS `MLSMessageType` control cases in `MLSMessagePayload.swift`.
 */
sealed class ParsedMlsControlMessage {
    abstract val messageType: String

    data class Reaction(
        val messageId: String,
        val emoji: String,
        val action: String,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "reaction"
    }

    data class Edit(
        val targetMessageId: String,
        val newText: String,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "edit"
    }

    data class ReadReceipt(
        val messageId: String,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "readReceipt"
    }

    data class DeliveryAck(
        val messageId: String,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "deliveryAck"
    }

    data class Typing(
        val isTyping: Boolean,
        val ts: Long? = null,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "typing"
    }

    data class RecoveryRequest(
        val messageId: String,
        val epoch: Long,
        val sequenceNumber: Long,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "recoveryRequest"
    }

    data class AdminRoster(
        val version: Int,
        val admins: List<String>,
        val hash: String? = null,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "adminRoster"
    }

    data class AdminAction(
        val action: String,
        val targetDid: String,
        val timestamp: String? = null,
        val reason: String? = null,
    ) : ParsedMlsControlMessage() {
        override val messageType: String = "adminAction"
    }

    data class UnknownControl(
        override val messageType: String,
    ) : ParsedMlsControlMessage()
}

sealed class ParsedMlsMessage {
    internal abstract fun summaryLabel(): String

    data class PlainText(
        val text: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String = text
    }

    data class ImageMessage(
        val embed: MLSImageEmbedData,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String = caption.ifBlank { "Photo" }
    }

    data class AudioMessage(
        val embed: MLSAudioEmbedData,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String {
            val transcript = embed.transcript?.trim()?.takeIf { it.isNotEmpty() }
            return caption.ifBlank {
                if (transcript != null) "Voice message: $transcript" else "Voice message"
            }
        }
    }

    data class PostMessage(
        val embed: MLSPostEmbedData,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String {
            val handle = embed.authorHandle?.takeIf { it.isNotBlank() }
            return caption.ifBlank {
                if (handle != null) "Shared a post by @$handle" else "Shared a post"
            }
        }
    }

    data class LinkMessage(
        val embed: MLSLinkEmbedData,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String =
            caption.ifBlank {
                embed.title?.takeIf { it.isNotBlank() } ?: "Shared link: ${embed.displayDomain}"
            }
    }

    data class GifMessage(
        val embed: MLSGifEmbedData,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String {
            val title = embed.title?.takeIf { it.isNotBlank() }
            return caption.ifBlank {
                if (title != null) "GIF: $title" else "Sent a GIF"
            }
        }
    }

    data class GroupInvitationMessage(
        val embed: MLSGroupInvitationEmbedData,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String = caption.ifBlank { "Group invitation" }
    }

    /** An attachment or payload this app cannot display; [caption] is the text sent with it, if any. */
    data class UnsupportedAttachment(
        val embedType: String,
        val caption: String,
    ) : ParsedMlsMessage() {
        override fun summaryLabel(): String =
            caption.ifBlank {
                unsupportedAttachmentLabel(embedType).substringBefore('\n')
            }
    }
}

/**
 * Result of parsing an inbound MLS message payload: the display content, an
 * optional [replyTo] target resolved from top-level `replyTo`, and an optional
 * structured [control] message when `messageType` is a non-display control frame.
 */
data class ParsedMlsPayload(
    val message: ParsedMlsMessage,
    val replyTo: MLSReplyRef? = null,
    val control: ParsedMlsControlMessage? = null,
)

object MLSBlobCrypto {
    private const val AES_KEY_SIZE = 32
    private const val GCM_IV_SIZE = 12
    private const val GCM_TAG_BITS = 128
    private const val HEX_RADIX = 16
    private const val BYTE_MASK = 0xFF
    private const val NIBBLE_MASK = 0x0F
    private const val NIBBLE_BITS = 4
    private val SECURE_RANDOM = SecureRandom()
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun encrypt(plaintext: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        val key = ByteArray(AES_KEY_SIZE).also { SECURE_RANDOM.nextBytes(it) }
        val iv = ByteArray(GCM_IV_SIZE).also { SECURE_RANDOM.nextBytes(it) }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val keySpec = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
        val ciphertext = cipher.doFinal(plaintext)

        return Triple(ciphertext, key, iv)
    }

    fun decrypt(
        ciphertext: ByteArray,
        key: ByteArray,
        iv: ByteArray,
        expectedSha256Hex: String,
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val actualSha256 = digest.digest(ciphertext)
        val actualSha256Hex = bytesToHex(actualSha256)

        if (!actualSha256Hex.equals(expectedSha256Hex, ignoreCase = true)) {
            throw IllegalArgumentException("SHA-256 mismatch: expected $expectedSha256Hex, got $actualSha256Hex")
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val keySpec = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
        return cipher.doFinal(ciphertext)
    }

    fun base64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun base64Decode(str: String): ByteArray = Base64.getDecoder().decode(str.trim())

    fun bytesToHex(bytes: ByteArray): String {
        val result = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and BYTE_MASK
            result[i * 2] = HEX_CHARS[v ushr NIBBLE_BITS]
            result[i * 2 + 1] = HEX_CHARS[v and NIBBLE_MASK]
        }
        return String(result)
    }

    fun hexToBytes(hex: String): ByteArray {
        val cleaned = hex.trim()
        val len = cleaned.length
        require(len % 2 == 0) { "Hex string must have even length: $len" }
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            val high = Character.digit(cleaned[i], HEX_RADIX)
            val low = Character.digit(cleaned[i + 1], HEX_RADIX)
            require(high != -1 && low != -1) { "Invalid hex character in: $cleaned" }
            data[i / 2] = ((high shl NIBBLE_BITS) or low).toByte()
            i += 2
        }
        return data
    }
}

private val jsonParser =
    Json {
        ignoreUnknownKeys = true
    }

private val ENVELOPE_KEYS = listOf("messageType", "text", "embed")

fun isDisplayableMlsMessageType(messageType: String): Boolean = messageType in DISPLAYABLE_MLS_MESSAGE_TYPES

/**
 * Parses an inbound MLS payload into a structured [ParsedMlsControlMessage] when
 * `messageType` is a non-display control/protocol frame (`reaction`, `edit`,
 * `readReceipt`, `deliveryAck`, `typing`, `recoveryRequest`, `adminRoster`,
 * `adminAction`, or an unrecognized future `messageType`). Returns `null` for
 * displayable messages (`text`, `audio`, `image`, `system`) and non-protocol text.
 */
fun parseMlsControlPayload(text: String): ParsedMlsControlMessage? =
    MlsJsonFieldReader.parseJsonObject(text)?.let(MlsControlPayloadDecoder::decode)

/**
 * Parse an inbound MLS message payload into display content, an optional
 * reply target, and an optional control frame. Tolerant: non-JSON and malformed
 * JSON come back as typed text, missing/extra embed fields never throw, and
 * control messages or unrecognized embeds never expose raw JSON.
 */
fun parseMlsPayload(text: String): ParsedMlsPayload {
    val payload = MlsJsonFieldReader.parseJsonObject(text)
    if (payload == null) {
        return ParsedMlsPayload(ParsedMlsMessage.PlainText(text))
    }
    val control = MlsControlPayloadDecoder.decode(payload)
    val parsed =
        if (control != null) {
            ParsedMlsPayload(
                message = ParsedMlsMessage.UnsupportedAttachment("unknown", ""),
                replyTo = null,
                control = control,
            )
        } else {
            val message = MlsEmbedPayloadDecoder.decodeDisplayMessage(payload)
            if (message == null) {
                ParsedMlsPayload(ParsedMlsMessage.PlainText(text))
            } else {
                val replyTo = MlsJsonFieldReader.parseReplyRef(payload)
                ParsedMlsPayload(message = message, replyTo = replyTo, control = null)
            }
        }
    return parsed
}

/**
 * Updates the text body of a stored MLS message payload for an authenticated
 * same-sender in-place `edit`, preserving any existing JSON envelope fields
 * (`replyTo`, `embed`, `version`, `recoveredMessageId`).
 */
internal fun applyMlsTextEditToPayloadJson(
    originalPlaintext: String?,
    newText: String,
): String {
    val existing = originalPlaintext?.let(MlsJsonFieldReader::parseJsonObject)
    val hasEnvelopeKey = existing != null && ENVELOPE_KEYS.any { it in existing }
    return if (existing != null && hasEnvelopeKey) {
        buildJsonObject {
            for ((key, value) in existing) {
                if (key != "text") {
                    put(key, value)
                }
            }
            if ("version" !in existing) {
                put("version", 1)
            }
            if ("messageType" !in existing) {
                put("messageType", "text")
            }
            put("text", newText)
        }.toString()
    } else {
        buildJsonObject {
            put("version", 1)
            put("messageType", "text")
            put("text", newText)
        }.toString()
    }
}

/** Single-line summary used in conversation list previews, reply chips, and archive rows. */
fun mlsMessageSummaryText(parsed: ParsedMlsMessage): String = parsed.summaryLabel()

/** What a bubble shows for an attachment this app cannot display: what it is, then what to do. */
fun unsupportedAttachmentLabel(embedType: String): String {
    val name =
        when (embedType) {
            "post" -> "Shared a post"
            "link" -> "Shared a link"
            "gif" -> "Sent a GIF"
            "audio" -> "Voice message"
            "groupInvitation" -> "Group invitation"
            "image" -> "Photo unavailable"
            else -> "Unsupported message"
        }
    return "$name\nOpen Catbird on another device to view it"
}

fun parseImageEmbed(text: String): ParsedMlsMessage = parseMlsPayload(text).message

private object MlsControlPayloadDecoder {
    fun decode(payload: JsonObject): ParsedMlsControlMessage? {
        val messageType =
            MlsJsonFieldReader
                .stringOrNull(payload, "messageType")
                ?.takeUnless(::isDisplayableMlsMessageType)
                ?: return null

        return when (messageType) {
            "reaction" -> decodeReaction(payload)
            "edit" -> decodeEdit(payload)
            "readReceipt" -> decodeMessageIdControl(payload, "readReceipt", ParsedMlsControlMessage::ReadReceipt)
            "deliveryAck" -> decodeMessageIdControl(payload, "deliveryAck", ParsedMlsControlMessage::DeliveryAck)
            "typing" -> decodeTyping(payload)
            "recoveryRequest" -> decodeRecoveryRequest(payload)
            "adminRoster" -> decodeAdminRoster(payload)
            "adminAction" -> decodeAdminAction(payload)
            else -> ParsedMlsControlMessage.UnknownControl(messageType)
        }
    }

    private fun decodeReaction(payload: JsonObject): ParsedMlsControlMessage {
        val nested = payload["reaction"] as? JsonObject
        val messageId =
            MlsJsonFieldReader.firstNonBlankString(
                nested to "messageId",
                nested to "targetMessageId",
                payload to "messageId",
                payload to "targetMessageId",
            )
        val emoji = MlsJsonFieldReader.firstNonBlankString(nested to "emoji", payload to "emoji")
        val actionRaw =
            MlsJsonFieldReader
                .firstNonBlankString(nested to "action", payload to "action")
                ?.lowercase()
                ?: "add"
        val isSupportedAction = actionRaw == "add" || actionRaw == "remove"
        val hasRequiredFields = messageId != null && emoji != null
        return if (hasRequiredFields && isSupportedAction) {
            ParsedMlsControlMessage.Reaction(
                messageId = checkNotNull(messageId),
                emoji = checkNotNull(emoji),
                action = actionRaw,
            )
        } else {
            ParsedMlsControlMessage.UnknownControl("reaction")
        }
    }

    private fun decodeEdit(payload: JsonObject): ParsedMlsControlMessage {
        val nested = payload["edit"] as? JsonObject
        val targetMessageId =
            MlsJsonFieldReader.firstNonBlankString(
                nested to "targetMessageId",
                nested to "messageId",
                payload to "targetMessageId",
            )
        val newText =
            (MlsJsonFieldReader.stringOrNull(nested, "newText") ?: MlsJsonFieldReader.stringOrNull(payload, "newText"))
                ?.takeIf { it.isNotBlank() }
        return if (targetMessageId != null && newText != null) {
            ParsedMlsControlMessage.Edit(targetMessageId = targetMessageId, newText = newText)
        } else {
            ParsedMlsControlMessage.UnknownControl("edit")
        }
    }

    private fun decodeMessageIdControl(
        payload: JsonObject,
        nestedKey: String,
        factory: (String) -> ParsedMlsControlMessage,
    ): ParsedMlsControlMessage {
        val nested = payload[nestedKey] as? JsonObject
        val id = MlsJsonFieldReader.firstNonBlankString(nested to "messageId", payload to "messageId")
        return if (id != null) factory(id) else ParsedMlsControlMessage.UnknownControl(nestedKey)
    }

    private fun decodeTyping(payload: JsonObject): ParsedMlsControlMessage {
        val nested = payload["typing"] as? JsonObject
        val isTyping =
            MlsJsonFieldReader.booleanOrNull(nested, "isTyping")
                ?: MlsJsonFieldReader.booleanOrNull(payload, "isTyping")
        val ts =
            MlsJsonFieldReader.longOrNull(nested, "ts")
                ?: MlsJsonFieldReader.longOrNull(payload, "ts")
        return if (isTyping != null) {
            ParsedMlsControlMessage.Typing(isTyping = isTyping, ts = ts)
        } else {
            ParsedMlsControlMessage.UnknownControl("typing")
        }
    }

    private fun decodeRecoveryRequest(payload: JsonObject): ParsedMlsControlMessage {
        val nested = payload["recoveryRequest"] as? JsonObject
        val messageId = MlsJsonFieldReader.firstNonBlankString(nested to "messageId", payload to "messageId")
        val epoch =
            MlsJsonFieldReader.longOrNull(nested, "epoch")
                ?: MlsJsonFieldReader.longOrNull(payload, "epoch")
        val seq =
            MlsJsonFieldReader.longOrNull(nested, "sequenceNumber")
                ?: MlsJsonFieldReader.longOrNull(nested, "sequence_number")
                ?: MlsJsonFieldReader.longOrNull(payload, "sequenceNumber")
        return if (messageId != null && epoch != null && seq != null) {
            ParsedMlsControlMessage.RecoveryRequest(
                messageId = messageId,
                epoch = epoch,
                sequenceNumber = seq,
            )
        } else {
            ParsedMlsControlMessage.UnknownControl("recoveryRequest")
        }
    }

    private fun decodeAdminRoster(payload: JsonObject): ParsedMlsControlMessage {
        val nested = payload["adminRoster"] as? JsonObject
        val version = MlsJsonFieldReader.intOrNull(nested, "version")
        val adminsArray = nested?.get("admins") as? JsonArray
        val admins =
            adminsArray?.mapNotNull { elem ->
                val prim = elem as? JsonPrimitive
                if (prim != null && prim.isString) prim.content.trim().takeIf { it.isNotEmpty() } else null
            }
        val hash = MlsJsonFieldReader.firstNonBlankString(nested to "hash")
        return if (version != null && admins != null) {
            ParsedMlsControlMessage.AdminRoster(version = version, admins = admins, hash = hash)
        } else {
            ParsedMlsControlMessage.UnknownControl("adminRoster")
        }
    }

    private fun decodeAdminAction(payload: JsonObject): ParsedMlsControlMessage {
        val nested = payload["adminAction"] as? JsonObject
        val action = MlsJsonFieldReader.firstNonBlankString(nested to "action")
        val targetDid = MlsJsonFieldReader.firstNonBlankString(nested to "targetDid", nested to "target_did")
        val timestamp = MlsJsonFieldReader.stringOrNumberOrNull(nested, "timestamp")?.trim()?.takeIf { it.isNotEmpty() }
        val reason = MlsJsonFieldReader.firstNonBlankString(nested to "reason")
        return if (action != null && targetDid != null) {
            ParsedMlsControlMessage.AdminAction(
                action = action,
                targetDid = targetDid,
                timestamp = timestamp,
                reason = reason,
            )
        } else {
            ParsedMlsControlMessage.UnknownControl("adminAction")
        }
    }
}

private object MlsEmbedPayloadDecoder {
    fun decodeDisplayMessage(payload: JsonObject): ParsedMlsMessage? {
        val body = MlsJsonFieldReader.stringOrNull(payload, "text")
        val embedElement = payload["embed"]
        val embed = embedElement as? JsonObject
        val hasProtocolType = MlsJsonFieldReader.stringOrNull(payload, "messageType") != null
        return when {
            embed != null -> decodeEmbed(embed, body.orEmpty())
            embedElement != null && hasProtocolType ->
                ParsedMlsMessage.UnsupportedAttachment("unknown", body.orEmpty())
            body != null -> ParsedMlsMessage.PlainText(body)
            "messageType" in payload -> ParsedMlsMessage.UnsupportedAttachment("unknown", "")
            else -> null
        }
    }

    private fun decodeEmbed(
        embed: JsonObject,
        caption: String,
    ): ParsedMlsMessage {
        // A missing type has always meant an image (the MLSImageEmbedWrapper default).
        val effectiveType = MlsJsonFieldReader.firstNonBlankString(embed to "type") ?: "image"
        val dataElement = embed["data"]
        val decoded =
            if (effectiveType == "image") {
                decodeImage(dataElement, caption)
            } else {
                (dataElement as? JsonObject)?.let { decodeStructuredEmbed(effectiveType, it, caption) }
            }
        return decoded ?: ParsedMlsMessage.UnsupportedAttachment(effectiveType, caption)
    }

    private fun decodeStructuredEmbed(
        type: String,
        data: JsonObject,
        caption: String,
    ): ParsedMlsMessage? =
        when (type) {
            "audio" -> decodeAudio(data)?.let { ParsedMlsMessage.AudioMessage(it, caption) }
            "post" -> decodePost(data)?.let { ParsedMlsMessage.PostMessage(it, caption) }
            "link" -> decodeLink(data)?.let { ParsedMlsMessage.LinkMessage(it, caption) }
            "gif" -> decodeGif(data)?.let { ParsedMlsMessage.GifMessage(it, caption) }
            "groupInvitation" ->
                decodeGroupInvitation(data)?.let { ParsedMlsMessage.GroupInvitationMessage(it, caption) }
            else -> null
        }

    private fun decodeImage(
        element: JsonElement?,
        caption: String,
    ): ParsedMlsMessage? {
        val decoded =
            element?.let {
                runCatching { jsonParser.decodeFromJsonElement<MLSImageEmbedData>(it) }.getOrNull()
            }
        val requiredNonBlank =
            decoded != null &&
                listOf(decoded.blobId, decoded.key, decoded.iv, decoded.sha256).all(String::isNotBlank)
        return if (decoded != null && requiredNonBlank) {
            ParsedMlsMessage.ImageMessage(decoded, caption)
        } else {
            null
        }
    }

    private fun decodeAudio(data: JsonObject): MLSAudioEmbedData? {
        val blobId = MlsJsonFieldReader.firstNonBlankString(data to "blob_id", data to "blobId")
        val key = MlsJsonFieldReader.firstNonBlankString(data to "key")
        val iv = MlsJsonFieldReader.firstNonBlankString(data to "iv")
        val sha256 = MlsJsonFieldReader.firstNonBlankString(data to "sha256")
        val size = MlsJsonFieldReader.longOrNull(data, "size") ?: 0L
        val durationMs =
            MlsJsonFieldReader.longOrNull(data, "duration_ms")
                ?: MlsJsonFieldReader.longOrNull(data, "durationMs")
                ?: 0L
        val requiredStrings = listOfNotNull(blobId, key, iv, sha256)
        val isValid = requiredStrings.size == 4 && size >= 0L && durationMs >= 0L
        return if (!isValid) {
            null
        } else {
            val contentType =
                MlsJsonFieldReader.firstNonBlankString(data to "content_type", data to "contentType")
                    ?: DEFAULT_MLS_AUDIO_CONTENT_TYPE
            val waveform =
                (data["waveform"] as? JsonArray)
                    ?.mapNotNull { sample ->
                        (sample as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull?.takeIf { it.isFinite() }
                    }.orEmpty()
            MLSAudioEmbedData(
                blobId = checkNotNull(blobId),
                key = checkNotNull(key),
                iv = checkNotNull(iv),
                sha256 = checkNotNull(sha256),
                contentType = contentType,
                size = size,
                durationMs = durationMs,
                waveform = waveform,
                transcript = MlsJsonFieldReader.stringOrNull(data, "transcript")?.takeIf { it.isNotBlank() },
            )
        }
    }

    private fun decodeLink(data: JsonObject): MLSLinkEmbedData? {
        val url = MlsJsonFieldReader.firstNonBlankString(data to "url", data to "uri") ?: return null
        return MLSLinkEmbedData(
            url = url,
            title = MlsJsonFieldReader.firstNonBlankString(data to "title"),
            description = MlsJsonFieldReader.firstNonBlankString(data to "description"),
            thumbnailUrl =
                MlsJsonFieldReader.firstNonBlankString(
                    data to "thumbnail_url",
                    data to "thumbnailUrl",
                    data to "thumbnailURL",
                ),
            domain = MlsJsonFieldReader.firstNonBlankString(data to "domain"),
        )
    }

    private fun decodeGif(data: JsonObject): MLSGifEmbedData? {
        val tenorUrl =
            MlsJsonFieldReader.firstNonBlankString(data to "tenor_url", data to "tenorUrl", data to "url").orEmpty()
        val mp4Url = MlsJsonFieldReader.firstNonBlankString(data to "mp4_url", data to "mp4Url").orEmpty()
        val thumbnailUrl =
            MlsJsonFieldReader.firstNonBlankString(
                data to "thumbnail_url",
                data to "thumbnailUrl",
                data to "thumbnailURL",
            )
        val hasAnyMediaUrl = tenorUrl.isNotEmpty() || mp4Url.isNotEmpty() || thumbnailUrl != null
        return if (!hasAnyMediaUrl) {
            null
        } else {
            MLSGifEmbedData(
                tenorUrl = tenorUrl,
                mp4Url = mp4Url,
                title = MlsJsonFieldReader.firstNonBlankString(data to "title"),
                thumbnailUrl = thumbnailUrl,
                width = MlsJsonFieldReader.intOrNull(data, "width")?.takeIf { it > 0 },
                height = MlsJsonFieldReader.intOrNull(data, "height")?.takeIf { it > 0 },
            )
        }
    }

    private fun decodePost(data: JsonObject): MLSPostEmbedData? {
        val uri = MlsJsonFieldReader.firstNonBlankString(data to "uri")
        val authorDid =
            MlsJsonFieldReader.firstNonBlankString(data to "author_did", data to "authorDid")
                ?: uri?.let(MlsPayloadValidators::extractAtUriAuthority)
        if (uri == null || authorDid == null) return null

        val authorHandle =
            MlsJsonFieldReader
                .firstNonBlankString(data to "author_handle", data to "authorHandle")
                ?.removePrefix("@")
                ?.takeIf { it.isNotEmpty() }
        val createdAt =
            (
                MlsJsonFieldReader.stringOrNumberOrNull(data, "created_at")
                    ?: MlsJsonFieldReader.stringOrNumberOrNull(data, "createdAt")
            )?.trim()?.takeIf { it.isNotEmpty() }
        val images =
            (data["images"] as? JsonArray)
                ?.mapNotNull { item -> (item as? JsonObject)?.let(::decodePostImage) }
                .orEmpty()

        return MLSPostEmbedData(
            uri = uri,
            cid = MlsJsonFieldReader.firstNonBlankString(data to "cid"),
            authorDid = authorDid,
            authorHandle = authorHandle,
            authorDisplayName = MlsJsonFieldReader.firstNonBlankString(data to "author_display_name", data to "authorDisplayName"),
            authorAvatar = MlsJsonFieldReader.firstNonBlankString(data to "author_avatar", data to "authorAvatar"),
            text = MlsJsonFieldReader.stringOrNull(data, "text")?.takeIf { it.isNotBlank() },
            createdAt = createdAt,
            likeCount = MlsJsonFieldReader.nonNegativeInt(data, "like_count", "likeCount"),
            replyCount = MlsJsonFieldReader.nonNegativeInt(data, "reply_count", "replyCount"),
            repostCount = MlsJsonFieldReader.nonNegativeInt(data, "repost_count", "repostCount"),
            images = images,
        )
    }

    private fun decodePostImage(image: JsonObject): MLSPostImageEmbedData? {
        val thumb = MlsJsonFieldReader.firstNonBlankString(image to "thumb") ?: return null
        return MLSPostImageEmbedData(
            thumb = thumb,
            fullsize = MlsJsonFieldReader.firstNonBlankString(image to "fullsize"),
            alt = MlsJsonFieldReader.firstNonBlankString(image to "alt"),
        )
    }

    private fun decodeGroupInvitation(data: JsonObject): MLSGroupInvitationEmbedData? {
        val candidate =
            MLSGroupInvitationEmbedData(
                authorityDid = MlsJsonFieldReader.firstNonBlankString(data to "authorityDid", data to "authority_did").orEmpty(),
                conversationId = MlsJsonFieldReader.firstNonBlankString(data to "conversationId", data to "conversation_id").orEmpty(),
                invitationTransitionId =
                    MlsJsonFieldReader
                        .firstNonBlankString(data to "invitationTransitionId", data to "invitation_transition_id")
                        .orEmpty(),
                invitedByDid = MlsJsonFieldReader.firstNonBlankString(data to "invitedByDid", data to "invited_by_did").orEmpty(),
                invitedByDeviceId =
                    MlsJsonFieldReader
                        .firstNonBlankString(data to "invitedByDeviceId", data to "invited_by_device_id")
                        .orEmpty(),
                recipientDid = MlsJsonFieldReader.firstNonBlankString(data to "recipientDid", data to "recipient_did").orEmpty(),
            )
        return candidate.takeIf(MlsPayloadValidators::isValidGroupInvitation)
    }
}

private object MlsJsonFieldReader {
    fun parseJsonObject(text: String): JsonObject? =
        text
            .takeIf { it.trimStart().startsWith("{") }
            ?.let { runCatching { jsonParser.parseToJsonElement(it) }.getOrNull() } as? JsonObject

    fun parseReplyRef(payload: JsonObject): MLSReplyRef? =
        firstNonBlankString((payload["replyTo"] as? JsonObject) to "messageId")?.let(::MLSReplyRef)

    fun firstNonBlankString(vararg candidates: Pair<JsonObject?, String>): String? =
        candidates.firstNotNullOfOrNull { (obj, key) ->
            stringOrNull(obj, key)?.trim()?.takeIf { it.isNotEmpty() }
        }

    fun stringOrNull(
        obj: JsonObject?,
        key: String,
    ): String? = (obj?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun stringOrNumberOrNull(
        obj: JsonObject?,
        key: String,
    ): String? = (obj?.get(key) as? JsonPrimitive)?.content?.takeIf { it != "null" }

    fun intOrNull(
        obj: JsonObject?,
        key: String,
    ): Int? = (obj?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    fun nonNegativeInt(
        obj: JsonObject?,
        primaryKey: String,
        fallbackKey: String,
    ): Int? = (intOrNull(obj, primaryKey) ?: intOrNull(obj, fallbackKey))?.takeIf { it >= 0 }

    fun longOrNull(
        obj: JsonObject?,
        key: String,
    ): Long? = (obj?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    fun booleanOrNull(
        obj: JsonObject?,
        key: String,
    ): Boolean? = (obj?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
}

private object MlsPayloadValidators {
    fun isValidGroupInvitation(ref: MLSGroupInvitationEmbedData): Boolean {
        val uuidsValid =
            listOf(ref.conversationId, ref.invitationTransitionId, ref.invitedByDeviceId)
                .all(::isCanonicalUuid)
        val didsValid =
            isBareDid(ref.invitedByDid) &&
                isBareDid(ref.recipientDid) &&
                ref.invitedByDid != ref.recipientDid
        return ref.authorityDid == GROUP_INVITATION_AUTHORITY_DID && uuidsValid && didsValid
    }

    private fun isCanonicalUuid(value: String): Boolean =
        value == value.lowercase() &&
            runCatching { UUID.fromString(value).toString().lowercase() == value }.getOrDefault(false)

    private fun isBareDid(value: String): Boolean {
        val utf8Count = value.toByteArray(Charsets.UTF_8).size
        val inBounds = utf8Count in MIN_BARE_DID_UTF8_BYTES..MAX_BARE_DID_UTF8_BYTES
        val noFragmentOrQuery = !value.contains('#') && !value.contains('?')
        return inBounds && value.startsWith("did:") && noFragmentOrQuery
    }

    fun extractAtUriAuthority(uri: String): String? =
        uri
            .takeIf { it.startsWith("at://") }
            ?.removePrefix("at://")
            ?.substringBefore('/')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun extractUrlHost(url: String): String? =
        runCatching { URI(url).host }
            .getOrNull()
            ?.trim()
            ?.removePrefix("www.")
            ?.takeIf { it.isNotEmpty() }
}
