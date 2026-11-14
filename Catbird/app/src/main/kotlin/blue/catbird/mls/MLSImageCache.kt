package blue.catbird.mls

import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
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
    private val cacheLock = Any()
    private val maxCacheBytes = 64 * 1024 * 1024
    private var currentCacheBytes = 0
    private val cache = LinkedHashMap<String, ByteArray>(64, 0.75f, true)

    fun putDecryptedBytes(blobId: String, plaintext: ByteArray) {
        if (plaintext.size > maxCacheBytes) return
        synchronized(cacheLock) {
            cache.put(blobId, plaintext)?.let { old ->
                currentCacheBytes -= old.size
            }
            currentCacheBytes += plaintext.size
            val iterator = cache.entries.iterator()
            while (currentCacheBytes > maxCacheBytes && iterator.hasNext()) {
                val eldest = iterator.next()
                currentCacheBytes -= eldest.value.size
                iterator.remove()
            }
        }
    }

    private fun getCachedBytes(blobId: String): ByteArray? = synchronized(cacheLock) {
        cache[blobId]
    }

    suspend fun getImageBytes(
        blobId: String,
        key: ByteArray,
        iv: ByteArray,
        sha256Hex: String,
    ): ByteArray = withContext(ioDispatcher) {
        getCachedBytes(blobId)?.let { return@withContext it }

        val ciphertext = downloadEncryptedBlob(blobId)
        val plaintext = withContext(defaultDispatcher) {
            MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
        }
        putDecryptedBytes(blobId, plaintext)
        plaintext
    }

    internal fun downloadEncryptedBlob(blobId: String): ByteArray {
        val trimmed = blobId.trim()
        val parts = trimmed.split('|', limit = 3)
        if (parts.size == 3 && parts.all { it.isNotBlank() }) {
            return sdkManager.fetchSpaceBlob(
                spaceUri = parts[0],
                repoDid = parts[1],
                cid = parts[2],
            )
        }
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val transport = sdkManager.pushFetchTransportOrNull() as? AndroidPlatformTransport
                ?: throw IllegalStateException("MLS Space media transport unavailable for $blobId")
            val response = transport.executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = trimmed,
                    headers = emptyList(),
                    body = null,
                )
            )
            if (response.status.toInt() !in 200..299) {
                throw IllegalStateException("Space media fetch failed for $blobId: HTTP ${response.status}")
            }
            return response.body
        }
        throw IllegalArgumentException(
            "Attachment locator must be a 3-part Space locator `{spaceURI}|{repoDID}|{cid}` (mls-ds getBlob is retired): $blobId"
        )
    }
}
