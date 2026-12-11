package blue.catbird.util

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream

/**
 * DAG-CBOR (IPLD canonical CBOR) encoder used to compute ATProto record CIDs.
 *
 * Canonical form per IPLD DAG-CBOR spec:
 * - Map keys are strings sorted by encoded length, then bytewise.
 * - Integers use the shortest definite-length encoding.
 * - No floats allowed.
 * - CID links are encoded as a tag-42 byte string of the raw (multihash) CID bytes.
 *
 * ATProto records are JSON maps; reply/embed refs carry `{ uri, cid }` where
 * `cid` is a base32 CIDv1 string that must be encoded as a tag-42 link.
 */
object DagCbor {
    private const val TAG_CID = 42L

    private object Major {
        const val UINT = 0x00
        const val NEGINT = 0x20
        const val BYTE = 0x40
        const val TEXT = 0x60
        const val ARRAY = 0x80
        const val MAP = 0xA0
        const val TAG = 0xC0
        const val SIMPLE = 0xE0
    }

    fun encode(element: JsonElement): ByteArray {
        val out = ByteArrayOutputStream()
        write(out, element)
        return out.toByteArray()
    }

    private fun write(
        out: ByteArrayOutputStream,
        element: JsonElement,
    ) {
        when (element) {
            is JsonPrimitive -> writePrimitive(out, element)
            is JsonArray -> {
                writeHead(out, Major.ARRAY, element.size.toLong())
                element.forEach { write(out, it) }
            }
            is JsonObject -> writeObject(out, element)
        }
    }

    private fun writePrimitive(
        out: ByteArrayOutputStream,
        p: JsonPrimitive,
    ) {
        val bool = p.booleanOrNull
        if (bool != null) {
            out.write(if (bool) 0xF5 else 0xF4)
            return
        }
        val int = p.intOrNull
        if (int != null) {
            writeHead(out, Major.UINT, int.toLong())
            return
        }
        val long = p.longOrNull
        if (long != null) {
            writeHead(out, Major.UINT, long)
            return
        }
        if (p.doubleOrNull != null) {
            throw IllegalArgumentException("DAG-CBOR forbids floats")
        }
        val content = p.contentOrNull ?: return
        if (isCidString(content)) {
            writeHead(out, Major.TAG, TAG_CID)
            val cidBytes = decodeCid(content)
            writeByteString(out, cidBytes)
        } else {
            writeByteString(out, content.toByteArray(Charsets.UTF_8))
        }
    }

    private fun writeObject(
        out: ByteArrayOutputStream,
        obj: JsonObject,
    ) {
        // Canonical key order: by encoded byte-string length, then bytewise.
        val entries =
            obj.toList().sortedWith(
                compareBy({ it.first.toByteArray(Charsets.UTF_8).size }, { it.first }),
            )
        writeHead(out, Major.MAP, entries.size.toLong())
        for ((k, v) in entries) {
            writeText(out, k)
            write(out, v)
        }
    }

    private fun writeUnsigned(
        out: ByteArrayOutputStream,
        value: Long,
    ) {
        writeHead(out, Major.UINT, value)
    }

    private fun writeHead(
        out: ByteArrayOutputStream,
        major: Int,
        value: Long,
    ) {
        when {
            value < 24 -> out.write(major or value.toInt())
            value <= 0xFF -> {
                out.write(major or 24)
                out.write(value.toInt())
            }
            value <= 0xFFFF -> {
                out.write(major or 25)
                out.write((value.toInt() ushr 8) and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            value <= 0xFFFFFFFFL -> {
                out.write(major or 26)
                out.write(((value ushr 24) and 0xFF).toInt())
                out.write(((value ushr 16) and 0xFF).toInt())
                out.write(((value ushr 8) and 0xFF).toInt())
                out.write((value and 0xFF).toInt())
            }
            else -> {
                out.write(major or 27)
                for (shift in 56 downTo 0 step 8) {
                    out.write(((value ushr shift) and 0xFF).toInt())
                }
            }
        }
    }

    private fun writeByteString(
        out: ByteArrayOutputStream,
        bytes: ByteArray,
    ) {
        writeHead(out, Major.BYTE, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeText(
        out: ByteArrayOutputStream,
        text: String,
    ) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeHead(out, Major.TEXT, bytes.size.toLong())
        out.write(bytes)
    }

    /** Detect a CIDv1 base32 string (starts with 'b' followed by valid CIDv1 header + multihash). */
    private fun isCidString(s: String): Boolean {
        if (s.length < 50 || s[0] != 'b' || !s.all { it in CID_BASE32_ALPHABET }) return false
        val data = base32Decode(s.substring(1))
        val hashLen = if (data.size >= 6 && data[0] == 0x01.toByte()) data[3].toInt() and 0xFF else 0
        return hashLen > 0 && data.size == 4 + hashLen
    }

    /**
     * Decode a CIDv1 base32 string into its raw multihash bytes (the payload a
     * DAG-CBOR link wraps). Returns the full multihash (hash code + length +
     * digest); the version+codec prefix is not part of the link byte content in
     * DAG-CBOR (tag 42 encodes the multihash only).
     */
    private fun decodeCid(cid: String): ByteArray {
        // base32 without padding
        val data = base32Decode(cid.substring(1))
        // data = [version][codec][multihash...]; multihash = [code][len][digest]
        return data.copyOfRange(4, data.size)
    }

    private const val BASE32 = "abcdefghijklmnopqrstuvwxyz234567"
    private val CID_BASE32_ALPHABET = BASE32.toSet()

    private fun base32Decode(input: String): ByteArray {
        var bits = 0
        var value = 0
        val out = java.io.ByteArrayOutputStream()
        for (c in input) {
            value = (value shl 5) or BASE32.indexOf(c)
            bits += 5
            if (bits >= 8) {
                out.write((value ushr (bits - 8)) and 0xFF)
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}
