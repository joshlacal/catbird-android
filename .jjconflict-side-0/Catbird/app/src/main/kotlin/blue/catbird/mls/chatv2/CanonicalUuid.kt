package blue.catbird.mls.chatv2

import java.security.SecureRandom

/**
 * Canonical lowercase UUIDv4, the only device/token identifier spelling the
 * clean-chat protocol accepts.
 *
 * Nest and the delivery service both re-validate this grammar and reject on any
 * deviation, so a value that fails here would fail on the wire too — producing an
 * opaque rejection far from its cause. Validating locally keeps the failure where
 * the bad value was minted.
 *
 * `java.util.UUID.toString()` already emits lowercase canonical form, but it will
 * also happily render a v1 or nil UUID, so parsing alone is not the check.
 */
object CanonicalUuid {

    private val GRAMMAR = Regex(
        "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    )

    private val random = SecureRandom()

    /** True only for a canonical lowercase UUID whose version is 4 and variant is RFC 4122. */
    fun isValid(value: String): Boolean = GRAMMAR.matches(value)

    /** Mint a fresh canonical v4. */
    fun generate(): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
        val hex = blue.catbird.mls.MLSBlobCrypto.bytesToHex(bytes)
        return buildString {
            append(hex, 0, 8).append('-')
            append(hex, 8, 12).append('-')
            append(hex, 12, 16).append('-')
            append(hex, 16, 20).append('-')
            append(hex, 20, 32)
        }
    }

    /** [value] if canonical, else null. */
    fun canonicalOrNull(value: String?): String? =
        value?.takeIf(::isValid)
}
