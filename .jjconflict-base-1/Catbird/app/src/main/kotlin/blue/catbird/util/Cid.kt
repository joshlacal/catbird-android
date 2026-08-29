package blue.catbird.util

import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

/**
 * Computes ATProto record CIDs (CIDv1) from DAG-CBOR-encoded records.
 *
 * A CIDv1 for an atproto record is:
 *   <version=0x01><codec=dag-cbor 0x71><multihash sha2-256>
 * base32 (lowercase, RFC 4648, no padding) encoded, prefixed with 'b'.
 *
 * This is what `com.atproto.repo.applyWrites` reply/embed refs and
 * thread-parent/root refs require: the CID of the record being created is
 * computed locally before the server assigns an rkey, enabling a single atomic
 * applyWrites with reply chains pre-wired.
 */
object Cid {

    private const val VERSION = 0x01
    private const val CODEC_DAG_CBOR = 0x71
    private const val HASH_SHA256 = 0x12

    /** Compute the CIDv1 base32 string for a JSON record. */
    fun compute(record: JsonElement): String {
        return computeFromDagCbor(DagCbor.encode(record))
    }

    /** Compute the CIDv1 base32 string from already-DAG-CBOR bytes. */
    fun computeFromDagCbor(dagCbor: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(dagCbor)
        val multihash = ByteArray(2 + digest.size)
        multihash[0] = HASH_SHA256.toByte()
        multihash[1] = digest.size.toByte()
        digest.copyInto(multihash, 2)

        val cidBytes = ByteArray(2 + multihash.size)
        cidBytes[0] = VERSION.toByte()
        cidBytes[1] = CODEC_DAG_CBOR.toByte()
        multihash.copyInto(cidBytes, 2)

        return "b" + Base32.encode(cidBytes)
    }
}

/** RFC 4648 lowercase base32 (no padding) for CID multibase. */
object Base32 {
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"

    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer ushr (bits - 5)) and 0x1F])
                bits -= 5
            }
        }
        if (bits > 0) {
            sb.append(ALPHABET[(buffer shl (5 - bits)) and 0x1F])
        }
        return sb.toString()
    }

    fun decode(input: String): ByteArray {
        var buffer = 0
        var bits = 0
        val out = java.io.ByteArrayOutputStream((input.length * 5) / 8)
        for (c in input) {
            val idx = ALPHABET.indexOf(c)
            if (idx < 0) continue
            buffer = (buffer shl 5) or idx
            bits += 5
            if (bits >= 8) {
                out.write((buffer ushr (bits - 8)) and 0xFF)
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}
