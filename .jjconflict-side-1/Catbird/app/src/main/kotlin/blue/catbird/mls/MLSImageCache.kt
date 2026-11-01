package blue.catbird.mls

import android.util.LruCache
import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory decrypted Space media LRU cache.
 */
@Singleton
class MLSImageCache @Inject constructor(
    private val sdkManager: MlsSdkManager,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val cache = object : LruCache<String, ByteArray>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    fun putDecryptedBytes(blobId: String, plaintext: ByteArray) {
        cache.put(blobId, plaintext)
    }

    suspend fun getImageBytes(
        blobId: String,
        key: ByteArray,
        iv: ByteArray,
        sha256Hex: String,
    ): ByteArray = withContext(ioDispatcher) {
        cache.get(blobId)?.let { return@withContext it }

        val transport = sdkManager.pushFetchTransportOrNull() as? AndroidPlatformTransport
            ?: throw IllegalStateException("MLS Space media transport unavailable for $blobId")
        val response = transport.executeHttp(
            PlatformHttpRequest(
                method = "GET",
                url = blobId,
                headers = emptyList(),
                body = null,
            )
        )
        if (response.status.toInt() !in 200..299) {
            throw IllegalStateException("Space media fetch failed for $blobId: HTTP ${response.status}")
        }
        val plaintext = withContext(defaultDispatcher) {
            MLSBlobCrypto.decrypt(response.body, key, iv, sha256Hex)
        }
        cache.put(blobId, plaintext)
        plaintext
    }
}
