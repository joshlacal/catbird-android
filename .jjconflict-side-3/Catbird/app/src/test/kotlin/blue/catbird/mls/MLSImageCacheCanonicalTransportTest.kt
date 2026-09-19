package blue.catbird.mls

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MLSImageCacheCanonicalTransportTest {

    @Test
    fun downloadsCiphertextThroughCanonicalBlobReaderAndCachesByBlobId() = runTest {
        val (ciphertext, key, iv, sha256Hex) = encryptedFixture()
        val reader = RecordingCanonicalBlobReader(ciphertext)
        val cache = MLSImageCache(reader)

        val first = cache.getImageBytes("blob-1", key = key, iv = iv, sha256Hex = sha256Hex)

        assertArrayEquals(byteArrayOf(1, 2, 3), first)
        assertEquals(listOf("blob-1"), reader.requestedBlobIds)
    }

    @Test
    fun canonicalBlobReaderFailureDoesNotPopulateCache() = runTest {
        val reader = RecordingCanonicalBlobReader(null)
        val cache = MLSImageCache(reader)

        val first = runCatching {
            cache.getImageBytes("blob-2", key = key(), iv = iv(), sha256Hex = hash())
        }.exceptionOrNull()
        val second = runCatching {
            cache.getImageBytes("blob-2", key = key(), iv = iv(), sha256Hex = hash())
        }.exceptionOrNull()

        assertEquals("Canonical blob read failed for blob-2", first?.message)
        assertEquals("Canonical blob read failed for blob-2", second?.message)
        assertEquals(listOf("blob-2", "blob-2"), reader.requestedBlobIds)
    }

    private fun key() = ByteArray(32) { it.toByte() }
    private fun iv() = ByteArray(12) { (it + 1).toByte() }
    private fun hash() = "00".repeat(32)

    private fun encryptedFixture(): Fixture {
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(byteArrayOf(1, 2, 3))
        val sha256Hex = MLSBlobCrypto.bytesToHex(
            java.security.MessageDigest.getInstance("SHA-256").digest(ciphertext),
        )
        return Fixture(ciphertext, key, iv, sha256Hex)
    }

    private data class Fixture(
        val ciphertext: ByteArray,
        val key: ByteArray,
        val iv: ByteArray,
        val sha256Hex: String,
    )

    private class RecordingCanonicalBlobReader(
        private val result: ByteArray?,
    ) : CanonicalBlobReader {
        val requestedBlobIds = mutableListOf<String>()

        override suspend fun getBlob(blobId: String): ByteArray? {
            requestedBlobIds += blobId
            return result
        }
    }
}
