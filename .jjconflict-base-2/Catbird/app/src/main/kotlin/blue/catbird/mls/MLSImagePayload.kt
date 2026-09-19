package blue.catbird.mls

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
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
    val replyTo: MLSReplyRef? = null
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
    val messageId: String
)

@Serializable
data class MLSImageEmbedWrapper(
    val type: String = "image",
    val data: MLSImageEmbedData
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
    val blurhash: String? = null
)

sealed class ParsedMlsMessage {
    data class PlainText(val text: String, val invitation: GroupInvitationReference? = null) : ParsedMlsMessage()
    data class ImageMessage(val embed: MLSImageEmbedData, val caption: String) : ParsedMlsMessage()
}

/**
 * Result of parsing an inbound MLS message payload: the display content plus an
 * optional [replyTo] target resolved from the top-level `replyTo` field. The
 * reply target is orthogonal to whether the message is text or an image embed,
 * so it is carried alongside [message] rather than inside [ParsedMlsMessage].
 */
data class ParsedMlsPayload(
    val message: ParsedMlsMessage,
    val replyTo: MLSReplyRef? = null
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
        expectedSha256Hex: String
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

private val jsonParser = Json {
    ignoreUnknownKeys = true
}

/**
 * Parse an inbound MLS message payload into display content plus an optional
 * reply target. Tolerant: non-JSON, malformed JSON, or an absent/unknown
 * `replyTo` all degrade to a plain message with `replyTo == null` and never
 * throw (forward/backward compatible with clients that don't emit `replyTo`).
 */
fun parseMlsPayload(text: String): ParsedMlsPayload {
    if (!text.trimStart().startsWith("{")) {
        return ParsedMlsPayload(ParsedMlsMessage.PlainText(text))
    }
    return try {
        val objectValue = jsonParser.parseToJsonElement(text).jsonObject
        val invitationEmbed = objectValue["embed"] as? JsonObject
        if (invitationEmbed?.get("type")?.jsonPrimitive?.contentOrNull == "groupInvitation") {
            val literal = objectValue["text"]?.jsonPrimitive?.contentOrNull ?: text
            val invitation = runCatching {
                require(objectValue.keys == setOf("version", "messageType", "text", "embed"))
                require(objectValue["version"]?.jsonPrimitive?.intOrNull == 1)
                require(objectValue["messageType"]?.jsonPrimitive?.content == "text")
                require(literal.isNotBlank() && literal.toByteArray(Charsets.UTF_8).size <= 16_384)
                require(invitationEmbed.keys == setOf("type", "data"))
                parseInvitationReference(invitationEmbed.getValue("data"))
            }.getOrNull()
            return ParsedMlsPayload(ParsedMlsMessage.PlainText(literal, invitation))
        }
        val payload = jsonParser.decodeFromString<MLSMessagePayload>(text)
        val embed = payload.embed
        val message = if (embed != null && embed.type == "image") {
            ParsedMlsMessage.ImageMessage(embed.data, payload.text)
        } else {
            ParsedMlsMessage.PlainText(payload.text)
        }
        ParsedMlsPayload(message, payload.replyTo)
    } catch (e: Exception) {
        ParsedMlsPayload(ParsedMlsMessage.PlainText(text))
    }
}

fun parseImageEmbed(text: String): ParsedMlsMessage = parseMlsPayload(text).message
