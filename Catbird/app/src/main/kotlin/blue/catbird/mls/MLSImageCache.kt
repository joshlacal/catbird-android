package blue.catbird.mls

import blue.catbird.di.DefaultDispatcher
import blue.catbird.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.LinkedHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory decrypted Space media LRU cache scoped by canonical account DID,
 * blob locator, normalized ciphertext SHA-256, and cryptographic key/IV digest.
 */
@Singleton
class MLSImageCache @Inject constructor(
    private val sdkManager: MlsSdkManager,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    internal data class CacheKey(
        val accountDid: String,
        val blobId: String,
        val sha256Hex: String,
        val cryptoDigestHex: String,
    )

    private val cacheLock = Any()
    private val maxCacheBytes = 64 * 1024 * 1024
    private var currentCacheBytes = 0
    private val cache = LinkedHashMap<CacheKey, ByteArray>(64, 0.75f, true)

    internal fun buildCacheKey(
        accountDid: String,
        blobId: String,
        key: ByteArray,
        iv: ByteArray,
        sha256Hex: String,
    ): CacheKey? {
        val canonicalDid = MlsSdkManager.stripDidFragment(accountDid)
        if (canonicalDid.isEmpty()) return null
        return CacheKey(
            accountDid = canonicalDid,
            blobId = blobId.trim(),
            sha256Hex = sha256Hex.trim().lowercase(),
            cryptoDigestHex = computeCryptoDigestHex(key, iv),
        )
    }

    internal fun putDecryptedBytes(cacheKey: CacheKey, plaintext: ByteArray) {
        if (plaintext.size > maxCacheBytes) return
        val stored = plaintext.copyOf()
        synchronized(cacheLock) {
            cache.put(cacheKey, stored)?.let { old ->
                currentCacheBytes -= old.size
                old.fill(0)
            }
            currentCacheBytes += stored.size
            val iterator = cache.entries.iterator()
            while (currentCacheBytes > maxCacheBytes && iterator.hasNext()) {
                val eldest = iterator.next()
                currentCacheBytes -= eldest.value.size
                eldest.value.fill(0)
                iterator.remove()
            }
        }
    }

    private fun getCachedBytes(cacheKey: CacheKey): ByteArray? = synchronized(cacheLock) {
        cache[cacheKey]?.copyOf()
    }

    fun evictAccount(accountDid: String) {
        val canonicalDid = MlsSdkManager.stripDidFragment(accountDid)
        if (canonicalDid.isEmpty()) return
        synchronized(cacheLock) {
            val iterator = cache.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key.accountDid == canonicalDid) {
                    currentCacheBytes -= entry.value.size
                    entry.value.fill(0)
                    iterator.remove()
                }
            }
            if (currentCacheBytes < 0) {
                currentCacheBytes = 0
            }
        }
    }

    fun clear() {
        synchronized(cacheLock) {
            cache.values.forEach { it.fill(0) }
            cache.clear()
            currentCacheBytes = 0
        }
    }

    internal fun cachedEntryCount(): Int = synchronized(cacheLock) { cache.size }

    internal fun currentCacheBytes(): Int = synchronized(cacheLock) { currentCacheBytes }

    internal fun peekStoredBytesForTesting(cacheKey: CacheKey): ByteArray? = synchronized(cacheLock) {
        cache[cacheKey]
    }

    suspend fun getImageBytes(
        blobId: String,
        key: ByteArray,
        iv: ByteArray,
        sha256Hex: String,
    ): ByteArray = withContext(ioDispatcher) {
        val cacheKey = sdkManager.currentDidOrNull()?.let { activeDid ->
            buildCacheKey(
                accountDid = activeDid,
                blobId = blobId,
                key = key,
                iv = iv,
                sha256Hex = sha256Hex,
            )
        }
        if (cacheKey != null) {
            getCachedBytes(cacheKey)?.let { return@withContext it }
        }

        val ciphertext = downloadEncryptedBlob(blobId)
        val plaintext = withContext(defaultDispatcher) {
            MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
        }
        // Re-verify active account DID before inserting so an account switch mid-fetch
        // never caches plaintext under the previous account.
        if (cacheKey != null) {
            val currentAfterDecrypt = sdkManager.currentDidOrNull()?.let(MlsSdkManager::stripDidFragment)
            if (currentAfterDecrypt == cacheKey.accountDid) {
                putDecryptedBytes(cacheKey, plaintext)
            }
        }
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

    companion object {
        private fun computeCryptoDigestHex(key: ByteArray, iv: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(ByteBuffer.allocate(4).putInt(key.size).array())
            digest.update(key)
            digest.update(ByteBuffer.allocate(4).putInt(iv.size).array())
            digest.update(iv)
            return MLSBlobCrypto.bytesToHex(digest.digest())
        }
    }
}
