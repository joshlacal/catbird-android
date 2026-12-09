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
        val locator = MlsSdkManager.parseSpaceBlobLocator(blobId)
            ?: throw IllegalArgumentException(
                "Attachment locator must be a 3-part Space locator `{spaceURI}|{repoDID}|{cid}` (mls-ds getBlob is retired): $blobId"
            )
        return sdkManager.fetchSpaceBlob(
            spaceUri = locator.spaceUri,
            repoDid = locator.repoDid,
            cid = locator.cid,
        )
    }
}
