package blue.catbird.services.mls

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Message padding for traffic analysis resistance.
 *
 * Format: [4-byte BE length of original message][original message bytes][PKCS7 padding to bucket size]
 *
 * Bucket sizes: 256, 512, 1024, 2048, 4096, 8192, 16384 bytes.
 * Messages exceeding the largest bucket are padded to the next multiple of 4096.
 */
object MLSMessagePadding {

    private val BUCKET_SIZES = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384)
    private const val LENGTH_HEADER_SIZE = 4
    private const val OVERFLOW_ALIGNMENT = 4096

    class PaddingError(message: String) : Exception(message)

    /**
     * Pad plaintext to the next bucket size.
     *
     * @param plaintext Original message bytes
     * @return Padded byte array: [4-byte BE length][plaintext][PKCS7 padding]
     */
    fun pad(plaintext: ByteArray): ByteArray {
        val totalUnpadded = LENGTH_HEADER_SIZE + plaintext.size
        val targetSize = selectBucket(totalUnpadded)
        val paddingLength = targetSize - totalUnpadded

        if (paddingLength <= 0 || paddingLength > 255) {
            // paddingLength == 0 shouldn't happen since bucket > totalUnpadded,
            // but guard against it. For >255 use multi-byte PKCS7 variant: fill with (paddingLength % 256) or 256.
            // Standard PKCS7 only supports up to 255 bytes of padding per block,
            // but we can extend: use (paddingLength and 0xFF) as the fill byte, minimum 1.
            val fillByte = if (paddingLength > 255) {
                (paddingLength % 256).let { if (it == 0) 256 else it }.toByte()
            } else {
                paddingLength.toByte()
            }
            val result = ByteArray(targetSize)
            ByteBuffer.wrap(result).order(ByteOrder.BIG_ENDIAN).putInt(plaintext.size)
            System.arraycopy(plaintext, 0, result, LENGTH_HEADER_SIZE, plaintext.size)
            for (i in totalUnpadded until targetSize) {
                result[i] = fillByte
            }
            return result
        }

        val padByte = paddingLength.toByte()
        val result = ByteArray(targetSize)
        ByteBuffer.wrap(result).order(ByteOrder.BIG_ENDIAN).putInt(plaintext.size)
        System.arraycopy(plaintext, 0, result, LENGTH_HEADER_SIZE, plaintext.size)
        for (i in totalUnpadded until targetSize) {
            result[i] = padByte
        }
        return result
    }

    /**
     * Remove padding and extract original plaintext.
     *
     * @param padded Padded byte array produced by [pad]
     * @return Original plaintext bytes
     * @throws PaddingError if the padded data is corrupted or invalid
     */
    fun unpad(padded: ByteArray): ByteArray {
        if (padded.size < LENGTH_HEADER_SIZE) {
            throw PaddingError("Padded data too short: ${padded.size} bytes")
        }

        val originalLength = ByteBuffer.wrap(padded, 0, LENGTH_HEADER_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .int

        if (originalLength < 0) {
            throw PaddingError("Invalid length header: $originalLength")
        }
        if (LENGTH_HEADER_SIZE + originalLength > padded.size) {
            throw PaddingError(
                "Length header ($originalLength) exceeds padded data size (${padded.size})"
            )
        }

        return padded.copyOfRange(LENGTH_HEADER_SIZE, LENGTH_HEADER_SIZE + originalLength)
    }

    private fun selectBucket(totalUnpadded: Int): Int {
        for (bucket in BUCKET_SIZES) {
            if (bucket >= totalUnpadded) return bucket
        }
        // Exceeds largest bucket: round up to next multiple of OVERFLOW_ALIGNMENT
        return ((totalUnpadded + OVERFLOW_ALIGNMENT - 1) / OVERFLOW_ALIGNMENT) * OVERFLOW_ALIGNMENT
    }
}
