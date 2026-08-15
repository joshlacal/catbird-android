package blue.catbird.services.mls

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles image processing, encryption, and upload for MLS chat.
 *
 * Flow: pick image -> read bytes -> detect type -> resize if needed ->
 *       encrypt (AES-GCM) -> upload encrypted blob -> return MLSImageEmbed
 *
 * Mirrors the iOS MLSImageSender + BlobCrypto behavior.
 */
@Singleton
class MLSImageSender @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apiClient: MLSAPIClient
) {
    companion object {
        private const val TAG = "MLSImageSender"
        private const val MAX_BLOB_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val AES_KEY_SIZE = 32 // 256-bit
        private const val GCM_IV_SIZE = 12
        private const val GCM_TAG_BITS = 128
    }

    /**
     * Process an image from a content URI, encrypt it, upload, and return embed metadata.
     *
     * @param uri Content URI from the photo picker
     * @param convoId Conversation ID for the upload
     * @return MLSImageEmbed on success, null on failure
     */
    suspend fun processAndUpload(uri: Uri, convoId: String): Result<MLSImageEmbed> {
        return try {
            // 1. Read image data
            val rawData = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(Exception("Could not read image"))

            // 2. Detect MIME type
            val detectedType = detectMimeType(rawData)

            // 3. Get dimensions
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawData, 0, rawData.size, options)
            val originalWidth = options.outWidth
            val originalHeight = options.outHeight

            if (originalWidth <= 0 || originalHeight <= 0) {
                return Result.failure(Exception("Invalid image format"))
            }

            // 4. Resize if needed (GIFs are passed through as-is to preserve animation)
            val (finalData, contentType, finalWidth, finalHeight) = if (detectedType == "image/gif") {
                if (rawData.size > MAX_BLOB_BYTES) {
                    return Result.failure(Exception("GIF too large (max 10 MB)"))
                }
                FitResult(rawData, detectedType, originalWidth, originalHeight)
            } else if (rawData.size <= MAX_BLOB_BYTES) {
                FitResult(rawData, detectedType, originalWidth, originalHeight)
            } else if (detectedType == "image/png") {
                fitPNG(rawData, originalWidth, originalHeight)
                    ?: return Result.failure(Exception("Image too large (max 10 MB)"))
            } else {
                fitJPEG(rawData, originalWidth, originalHeight)
                    ?: return Result.failure(Exception("Image too large (max 10 MB)"))
            }

            Log.i(TAG, "Image ready: ${finalWidth}x${finalHeight}, ${finalData.size} bytes, $contentType")

            // 5. Encrypt (AES-256-GCM)
            val encrypted = encrypt(finalData)

            // 6. Upload encrypted blob
            val uploadResult = apiClient.uploadBlob(encrypted.ciphertext, convoId)

            Log.i(TAG, "Uploaded image blob ${uploadResult.blobId}")

            Result.success(
                MLSImageEmbed(
                    blobId = uploadResult.blobId,
                    key = Base64.encodeToString(encrypted.key, Base64.NO_WRAP),
                    iv = Base64.encodeToString(encrypted.iv, Base64.NO_WRAP),
                    sha256 = encrypted.sha256Hex,
                    contentType = contentType,
                    size = finalData.size,
                    width = finalWidth,
                    height = finalHeight
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Image processing error: ${e.message}", e)
            Result.failure(e)
        }
    }

    // -- Format detection --

    private fun detectMimeType(data: ByteArray): String {
        if (data.size < 12) return "image/jpeg"
        val h = data.sliceArray(0 until 12)
        return when {
            h[0] == 0x89.toByte() && h[1] == 0x50.toByte() && h[2] == 0x4E.toByte() && h[3] == 0x47.toByte() -> "image/png"
            h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> "image/jpeg"
            h[0] == 0x47.toByte() && h[1] == 0x49.toByte() && h[2] == 0x46.toByte() -> "image/gif"
            h[4] == 0x66.toByte() && h[5] == 0x74.toByte() && h[6] == 0x79.toByte() && h[7] == 0x70.toByte() -> "image/heic"
            else -> "image/jpeg"
        }
    }

    // -- Fit helpers --

    private data class FitResult(
        val data: ByteArray,
        val contentType: String,
        val width: Int,
        val height: Int
    )

    private fun fitPNG(rawData: ByteArray, origW: Int, origH: Int): FitResult? {
        var scale = 0.75f
        repeat(8) {
            val w = (origW * scale).toInt()
            val h = (origH * scale).toInt()
            val resized = resizeBitmap(rawData, w, h) ?: return@repeat
            val out = ByteArrayOutputStream()
            resized.compress(Bitmap.CompressFormat.PNG, 100, out)
            resized.recycle()
            val bytes = out.toByteArray()
            if (bytes.size <= MAX_BLOB_BYTES) {
                return FitResult(bytes, "image/png", w, h)
            }
            scale *= 0.75f
        }
        return null
    }

    private fun fitJPEG(rawData: ByteArray, origW: Int, origH: Int): FitResult? {
        // Try quality reduction at original size
        val original = BitmapFactory.decodeByteArray(rawData, 0, rawData.size) ?: return null
        for (quality in intArrayOf(80, 60, 40)) {
            val out = ByteArrayOutputStream()
            original.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (bytes.size <= MAX_BLOB_BYTES) {
                original.recycle()
                return FitResult(bytes, "image/jpeg", origW, origH)
            }
        }
        original.recycle()

        // Dimension + quality reduction
        var scale = 0.75f
        repeat(6) {
            val w = (origW * scale).toInt()
            val h = (origH * scale).toInt()
            val resized = resizeBitmap(rawData, w, h) ?: return@repeat
            for (quality in intArrayOf(80, 50)) {
                val out = ByteArrayOutputStream()
                resized.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                if (bytes.size <= MAX_BLOB_BYTES) {
                    resized.recycle()
                    return FitResult(bytes, "image/jpeg", w, h)
                }
            }
            resized.recycle()
            scale *= 0.75f
        }
        return null
    }

    private fun resizeBitmap(data: ByteArray, targetW: Int, targetH: Int): Bitmap? {
        val original = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val scaled = Bitmap.createScaledBitmap(original, targetW, targetH, true)
        if (scaled !== original) original.recycle()
        return scaled
    }

    // -- Encryption (AES-256-GCM, matching iOS BlobCrypto) --

    private data class EncryptedBlob(
        val ciphertext: ByteArray,
        val key: ByteArray,
        val iv: ByteArray,
        val sha256Hex: String
    )

    private fun encrypt(plaintext: ByteArray): EncryptedBlob {
        val random = SecureRandom()

        // Generate key and IV
        val key = ByteArray(AES_KEY_SIZE).also { random.nextBytes(it) }
        val iv = ByteArray(GCM_IV_SIZE).also { random.nextBytes(it) }

        // SHA-256 of plaintext (before encryption)
        val digest = MessageDigest.getInstance("SHA-256")
        val sha256 = digest.digest(plaintext)
        val sha256Hex = sha256.joinToString("") { "%02x".format(it) }

        // AES-256-GCM encryption
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val keySpec = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
        val ciphertext = cipher.doFinal(plaintext)

        return EncryptedBlob(ciphertext, key, iv, sha256Hex)
    }
}
