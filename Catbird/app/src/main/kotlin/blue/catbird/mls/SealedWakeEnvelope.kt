package blue.catbird.mls

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Client half of the sealed push wake envelope, version 2.
 *
 * The gateway (`nest`) seals the chat wake fields into one fixed-size blob so
 * the push provider sees only `{ "v": 2, "kid", "sealed" }`. The contract and
 * test vector are in `docs/security/2026-11-09-sealed-push-wake-envelope.md`
 * in the workspace root; the gateway reference is
 * `nest/catbird/src/services/push/wake_envelope.rs`.
 *
 * Pure `javax.crypto`, no Android types, so it runs in JVM unit tests.
 */
object SealedWakeEnvelope {
    const val VERSION = 2L
    const val ANDROID_APP_ID = "blue.catbird.android"

    const val NONCE_LEN = 12
    const val PLAINTEXT_LEN = 2560
    const val TAG_LEN = 16
    const val SEALED_LEN = NONCE_LEN + PLAINTEXT_LEN + TAG_LEN
    const val MAX_INLINE_CIPHERTEXT = 2200

    private const val HKDF_SALT = "catbird-push-wake-v2"
    private const val AAD_PREFIX = "catbird-push-wake-v2|"
    private const val HMAC_SHA256 = "HmacSHA256"
    private const val AES_GCM = "AES/GCM/NoPadding"

    private val HEADER_MEMBERS = setOf(
        "wakeKind",
        "conversationId",
        "generation",
        "seq",
        "epoch",
        "fetchRequired",
    )
    private val ENVELOPE_MEMBERS = setOf("v", "kid", "sealed")

    /** The AES-256-GCM key and the public key id, both derived from a pushKey. */
    class Keys internal constructor(internal val key: ByteArray, val kid: String) {
        /** Lowercase hex of the key; exposed for the known-answer test only. */
        internal fun keyHex(): String = hexLower(key)
    }

    /** An opened wake: the header fields plus the raw inline MLS ciphertext, if one was sent. */
    class OpenedWake(
        val wakeKind: String,
        val conversationId: String,
        val generation: Long,
        val seq: Long,
        val epoch: Long,
        val fetchRequired: Boolean,
        val ciphertext: ByteArray?,
    )

    /** `ikm` is the ASCII bytes of the pushKey exactly as issued (base64url text, not decoded). */
    fun deriveKeys(pushKey: String): Keys {
        val prk = hmacSha256(HKDF_SALT.toByteArray(Charsets.US_ASCII), pushKey.toByteArray(Charsets.US_ASCII))
        val key = hkdfExpand(prk, "key".toByteArray(Charsets.US_ASCII), 32)
        val kid = hexLower(hkdfExpand(prk, "kid".toByteArray(Charsets.US_ASCII), 8))
        return Keys(key, kid)
    }

    fun deriveKid(pushKey: String): String = deriveKeys(pushKey).kid

    fun aad(kid: String, appId: String): ByteArray = "$AAD_PREFIX$kid|$appId".toByteArray(Charsets.UTF_8)

    /** True when [catbird] declares version 2, whether or not it can be opened. */
    fun isVersion2(catbird: JsonObject): Boolean = envelopeVersion(catbird) == VERSION

    /** The `kid` of a version 2 object, or null when it is missing or not a string. */
    fun kidOf(catbird: JsonObject): String? = stringMember(catbird, "kid")

    /**
     * Opens a version 2 `catbird` object. Returns null on any failure: wrong
     * shape, wrong version, a `kid` that is not this key's, wrong sealed
     * length, failed authentication, non-zero padding, a header with missing
     * or unknown members, or `fetchRequired` disagreeing with whether a
     * ciphertext is present.
     */
    fun open(keys: Keys, catbird: JsonObject, appId: String = ANDROID_APP_ID): OpenedWake? {
        if (catbird.keys != ENVELOPE_MEMBERS) return null
        if (envelopeVersion(catbird) != VERSION) return null
        val kid = stringMember(catbird, "kid") ?: return null
        if (kid != keys.kid) return null
        val sealed = stringMember(catbird, "sealed") ?: return null
        // The gateway emits base64url without padding; the JDK decoder would also accept padding.
        if (sealed.contains('=')) return null
        val raw = runCatching { Base64.getUrlDecoder().decode(sealed) }.getOrNull() ?: return null
        if (raw.size != SEALED_LEN) return null

        val plain = runCatching {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keys.key, "AES"),
                GCMParameterSpec(TAG_LEN * 8, raw, 0, NONCE_LEN),
            )
            cipher.updateAAD(aad(kid, appId))
            cipher.doFinal(raw, NONCE_LEN, raw.size - NONCE_LEN)
        }.getOrNull() ?: return null
        return decodePlaintext(plain)
    }

    internal fun decodePlaintext(plain: ByteArray): OpenedWake? {
        if (plain.size != PLAINTEXT_LEN) return null
        val headerLen = u16be(plain, 0)
        val headerEnd = 2 + headerLen
        if (headerEnd + 2 > plain.size) return null
        val ctLen = u16be(plain, headerEnd)
        val ctStart = headerEnd + 2
        val ctEnd = ctStart + ctLen
        if (ctLen > MAX_INLINE_CIPHERTEXT || ctEnd > plain.size) return null
        for (i in ctEnd until plain.size) {
            if (plain[i] != 0.toByte()) return null
        }

        val headerText = runCatching {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(plain, 2, headerLen)).toString()
        }.getOrNull() ?: return null
        val header = runCatching { Json.parseToJsonElement(headerText).jsonObject }.getOrNull() ?: return null
        if (header.keys != HEADER_MEMBERS) return null
        val wakeKind = stringMember(header, "wakeKind") ?: return null
        val conversationId = stringMember(header, "conversationId") ?: return null
        val generation = longMember(header, "generation") ?: return null
        val seq = longMember(header, "seq") ?: return null
        val epoch = longMember(header, "epoch") ?: return null
        val fetchRequired = booleanMember(header, "fetchRequired") ?: return null
        if (fetchRequired != (ctLen == 0)) return null

        return OpenedWake(
            wakeKind = wakeKind,
            conversationId = conversationId,
            generation = generation,
            seq = seq,
            epoch = epoch,
            fetchRequired = fetchRequired,
            ciphertext = if (ctLen > 0) plain.copyOfRange(ctStart, ctEnd) else null,
        )
    }

    private fun envelopeVersion(catbird: JsonObject): Long? = longMember(catbird, "v")

    private fun stringMember(obj: JsonObject, name: String): String? =
        (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun longMember(obj: JsonObject, name: String): Long? =
        (obj[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun booleanMember(obj: JsonObject, name: String): Boolean? =
        (obj[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun u16be(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(key, HMAC_SHA256))
        return mac.doFinal(data)
    }

    /** RFC 5869 HKDF-Expand over HMAC-SHA256. */
    internal fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32) { "HKDF output length out of range" }
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var written = 0
        var counter = 1
        while (written < length) {
            previous = hmacSha256(prk, previous + info + byteArrayOf(counter.toByte()))
            val take = minOf(previous.size, length - written)
            previous.copyInto(out, written, 0, take)
            written += take
            counter += 1
        }
        return out
    }

    /** RFC 5869 HKDF-Extract over HMAC-SHA256; exposed so the RFC vector can be asserted. */
    internal fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray = hmacSha256(salt, ikm)

    internal fun hexLower(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
