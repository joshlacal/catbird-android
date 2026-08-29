package blue.catbird.mls

import java.util.UUID

internal object ConversationIdentity {
    private val LOWER_HEX = Regex("^[0-9a-f]+$")

    fun isCanonicalStableID(value: String): Boolean {
        if (value.length != 36 || value.lowercase() != value) return false
        val parsed = runCatching { UUID.fromString(value) }.getOrNull() ?: return false
        return parsed.toString() == value && parsed.version() == 4 && parsed.variant() == 2
    }

    fun decodeCanonicalGroupID(value: String): ByteArray? {
        if (value.isEmpty() || value.length % 2 != 0 || !LOWER_HEX.matches(value)) return null
        return ByteArray(value.length / 2) { index ->
            val high = value[index * 2].digitToInt(16)
            val low = value[index * 2 + 1].digitToInt(16)
            ((high shl 4) or low).toByte()
        }
    }

    /**
     * v16 stored some Rust hex strings as UTF-8 bytes instead of decoding
     * them. Raw cryptographic bytes win unless every byte is printable ASCII;
     * printable storage must be a canonical lowercase hex string or it is
     * malformed and cannot participate in an identity comparison.
     */
    fun canonicalizeStoredGroupID(value: ByteArray): ByteArray? {
        if (value.isEmpty()) return null
        val printableAscii = value.all { (it.toInt() and 0xff) in 0x20..0x7e }
        if (!printableAscii) return value.copyOf()
        return decodeCanonicalGroupID(value.toString(Charsets.US_ASCII))
    }

    fun encodeGroupID(value: ByteArray): String =
        value.joinToString(separator = "") { byte -> "%02x".format(byte) }

    fun normalizeDid(value: String): String = value.trim().lowercase()
}
