package blue.catbird.mls

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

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
     * Tolerant decode: absent / unknown → plain message (never throws).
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

sealed class ParsedMlsMessage {
    data class PlainText(
        val text: String,
    ) : ParsedMlsMessage()

    data class ImageMessage(
        val embed: MLSImageEmbedData,
        val caption: String,
    ) : ParsedMlsMessage()

    /** An attachment or payload this app cannot display; [caption] is the text sent with it, if any. */
    data class UnsupportedAttachment(
        val embedType: String,
        val caption: String,
    ) : ParsedMlsMessage()
}

/**
 * Result of parsing an inbound MLS message payload: the display content plus an
 * optional [replyTo] target resolved from the top-level `replyTo` field. The
 * reply target is orthogonal to whether the message is text or an image embed,
 * so it is carried alongside [message] rather than inside [ParsedMlsMessage].
 */
data class ParsedMlsPayload(
    val message: ParsedMlsMessage,
    val replyTo: MLSReplyRef? = null,
)

object MLSBlobCrypto {
    private const val AES_KEY_SIZE = 32
    private const val GCM_IV_SIZE = 12
    private const val GCM_TAG_BITS = 128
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

    fun base64Encode(bytes: ByteArray): String {
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun base64Decode(str: String): ByteArray {
        return Base64.getDecoder().decode(str.trim())
    }

    fun bytesToHex(bytes: ByteArray): String {
        val result = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            result[i * 2] = HEX_CHARS[v ushr 4]
            result[i * 2 + 1] = HEX_CHARS[v and 0x0F]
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
            val high = Character.digit(cleaned[i], 16)
            val low = Character.digit(cleaned[i + 1], 16)
            require(high != -1 && low != -1) { "Invalid hex character in: $cleaned" }
            data[i / 2] = ((high shl 4) or low).toByte()
            i += 2
        }
        return data
    }
}

private val jsonParser =
    Json {
        ignoreUnknownKeys = true
    }

/**
 * Parse an inbound MLS message payload into display content plus an optional
 * reply target. Tolerant: non-JSON and malformed JSON come back as typed, and
 * an absent or invalid `replyTo` gives `replyTo == null`. Never throws.
 *
 * The payload is read field by field because other clients send embed types
 * and control messages that [MLSMessagePayload] cannot decode; those must not
 * show up as raw JSON.
 */
fun parseMlsPayload(text: String): ParsedMlsPayload {
    val payload = parseJsonObject(text)
    val message = payload?.let(::displayMessage) ?: return ParsedMlsPayload(ParsedMlsMessage.PlainText(text))
    val replyTo = (payload["replyTo"] as? JsonObject)?.stringOrNull("messageId")?.let(::MLSReplyRef)
    return ParsedMlsPayload(message, replyTo)
}

/** Null when [text] is not a JSON object. */
private fun parseJsonObject(text: String): JsonObject? =
    text
        .takeIf { it.trimStart().startsWith("{") }
        ?.let { runCatching { jsonParser.parseToJsonElement(it) }.getOrNull() } as? JsonObject

/** Null when [payload] has none of the payload fields: most likely JSON the sender typed. */
private fun displayMessage(payload: JsonObject): ParsedMlsMessage? {
    val body = payload.stringOrNull("text")
    val embed = payload["embed"] as? JsonObject
    return when {
        embed != null -> parseEmbed(embed, body.orEmpty())
        body != null -> ParsedMlsMessage.PlainText(body)
        "messageType" in payload -> ParsedMlsMessage.UnsupportedAttachment("unknown", "")
        else -> null
    }
}

private fun parseEmbed(
    embed: JsonObject,
    caption: String,
): ParsedMlsMessage {
    val type = embed.stringOrNull("type")
    // A missing type has always meant an image (the MLSImageEmbedWrapper default).
    val image =
        embed["data"]
            ?.takeIf { type == null || type == "image" }
            ?.let { runCatching { jsonParser.decodeFromJsonElement<MLSImageEmbedData>(it) }.getOrNull() }
    return if (image != null) {
        ParsedMlsMessage.ImageMessage(image, caption)
    } else {
        ParsedMlsMessage.UnsupportedAttachment(type ?: "unknown", caption)
    }
}

private fun JsonObject.stringOrNull(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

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
