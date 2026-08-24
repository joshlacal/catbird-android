package blue.catbird.mls

import android.util.LruCache
import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSImageCache @Inject constructor(
    private val blobReader: CanonicalBlobReader,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val cache = object : LruCache<String, ByteArray>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int {
            return value.size
        }
    }

    suspend fun getImageBytes(
        blobId: String,
        key: ByteArray,
        iv: ByteArray,
        sha256Hex: String
    ): ByteArray = withContext(ioDispatcher) {
        cache.get(blobId)?.let { return@withContext it }

        Timber.i("Cache miss for blob=$blobId, downloading from server...")

        val ciphertext = blobReader.getBlob(blobId) ?: throw Exception(
            "Canonical blob read failed for $blobId"
        )

        val plaintext = withContext(defaultDispatcher) {
            MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
        }

        cache.put(blobId, plaintext)
        plaintext
    }
}
