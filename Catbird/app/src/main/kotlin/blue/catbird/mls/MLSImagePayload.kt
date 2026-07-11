package blue.catbird.mls

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
    val embed: MLSImageEmbedWrapper? = null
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
    data class PlainText(val text: String) : ParsedMlsMessage()
    data class ImageMessage(val embed: MLSImageEmbedData, val caption: String) : ParsedMlsMessage()
}

object MLSBlobCrypto {
    private const val AES_KEY_SIZE = 32
    private const val GCM_IV_SIZE = 12
    private const val GCM_TAG_BITS = 128

    fun encrypt(plaintext: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        val secureRandom = SecureRandom()
        val key = ByteArray(AES_KEY_SIZE).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_SIZE).also { secureRandom.nextBytes(it) }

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
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        val data = ByteArray(len / 2)
        for (i in 0 until len step 2) {
            data[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
        }
        return data
    }
}

private val jsonParser = Json {
    ignoreUnknownKeys = true
}

fun parseImageEmbed(text: String): ParsedMlsMessage {
    if (!text.trimStart().startsWith("{")) {
        return ParsedMlsMessage.PlainText(text)
    }
    return try {
        val payload = jsonParser.decodeFromString<MLSMessagePayload>(text)
        val embed = payload.embed
        if (embed != null && embed.type == "image") {
            ParsedMlsMessage.ImageMessage(embed.data, payload.text)
        } else {
            ParsedMlsMessage.PlainText(payload.text)
        }
    } catch (e: Exception) {
        ParsedMlsMessage.PlainText(text)
    }
}
