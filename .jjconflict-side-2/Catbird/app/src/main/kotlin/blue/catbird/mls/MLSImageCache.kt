package blue.catbird.mls

import android.util.LruCache
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.generated.BlueCatbirdMlsChatGetBlobParameters
import blue.catbird.petrel.generated.getBlob
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSImageCache @Inject constructor(
    private val atProtoClient: ATProtoClient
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
    ): ByteArray {
        cache.get(blobId)?.let { return it }

        Timber.i("Cache miss for blob=$blobId, downloading from server...")

        val params = BlueCatbirdMlsChatGetBlobParameters(blobId = blobId)
        val response = atProtoClient.blue.catbird.mlsChat.getBlob(params)

        val output = response.data ?: throw Exception(
            "Failed to download blob $blobId: HTTP ${response.responseCode} ${response.errorBody ?: ""}"
        )
        val ciphertext = output.data

        val plaintext = MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)

        cache.put(blobId, plaintext)
        return plaintext
    }
}
