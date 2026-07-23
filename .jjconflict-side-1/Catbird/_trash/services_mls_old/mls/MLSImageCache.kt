package blue.catbird.services.mls

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import android.util.LruCache
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cache for decrypted MLS chat images.
 *
 * Downloads encrypted blobs via MLSAPIClient, decrypts with AES-256-GCM,
 * validates SHA-256, and caches the resulting Bitmap in an LRU cache.
 */
@Singleton
class MLSImageCache @Inject constructor(
    private val apiClient: MLSAPIClient
) {
    companion object {
        private const val TAG = "MLSImageCache"
        private const val MAX_CACHE_SIZE = 50
        private const val GCM_TAG_BITS = 128
    }

    private val cache = LruCache<String, Bitmap>(MAX_CACHE_SIZE)

    /**
     * Get a decrypted image for the given embed, downloading and decrypting if not cached.
     *
     * @return Bitmap on success, null on failure
     */
    suspend fun getImage(embed: MLSImageEmbed): Bitmap? {
        // Check cache
        cache.get(embed.blobId)?.let { return it }

        return try {
            // Download encrypted blob
            val ciphertext = apiClient.getBlob(embed.blobId)

            // Decrypt
            val key = Base64.decode(embed.key, Base64.NO_WRAP)
            val iv = Base64.decode(embed.iv, Base64.NO_WRAP)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(key, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            val plaintext = cipher.doFinal(ciphertext)

            // Verify SHA-256
            val digest = MessageDigest.getInstance("SHA-256")
            val actualHash = digest.digest(plaintext).joinToString("") { "%02x".format(it) }
            if (actualHash != embed.sha256) {
                Log.e(TAG, "SHA-256 mismatch for blob ${embed.blobId}")
                return null
            }

            // Decode to Bitmap
            val bitmap = BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size)
            if (bitmap != null) {
                cache.put(embed.blobId, bitmap)
            }
            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load image ${embed.blobId}: ${e.message}", e)
            null
        }
    }

    private val bytesCache = LruCache<String, ByteArray>(MAX_CACHE_SIZE)

    /**
     * Get decrypted image bytes (useful for GIFs where Bitmap decoding loses animation).
     */
    suspend fun getImageBytes(embed: MLSImageEmbed): ByteArray? {
        bytesCache.get(embed.blobId)?.let { return it }

        return try {
            val ciphertext = apiClient.getBlob(embed.blobId)

            val key = Base64.decode(embed.key, Base64.NO_WRAP)
            val iv = Base64.decode(embed.iv, Base64.NO_WRAP)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keySpec = SecretKeySpec(key, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            val plaintext = cipher.doFinal(ciphertext)

            val digest = MessageDigest.getInstance("SHA-256")
            val actualHash = digest.digest(plaintext).joinToString("") { "%02x".format(it) }
            if (actualHash != embed.sha256) {
                Log.e(TAG, "SHA-256 mismatch for blob ${embed.blobId}")
                return null
            }

            bytesCache.put(embed.blobId, plaintext)
            plaintext
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load image bytes ${embed.blobId}: ${e.message}", e)
            null
        }
    }

    /**
     * Check if an image is expired (404 from server).
     */
    suspend fun isExpired(blobId: String): Boolean {
        return try {
            apiClient.getBlob(blobId)
            false
        } catch (e: MLSAPIError.HttpError) {
            e.statusCode == 404
        } catch (e: Exception) {
            false
        }
    }

    fun evict(blobId: String) {
        cache.remove(blobId)
    }

    fun clear() {
        cache.evictAll()
    }
}
