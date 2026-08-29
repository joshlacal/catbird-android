package blue.catbird.mls

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class MLSBlobCryptoTest {

    @Test
    fun `encrypt produces 32 byte key and 12 byte iv`() {
        val plaintext = "Test payload for key and IV generation".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)

        assertEquals(32, key.size)
        assertEquals(12, iv.size)
        assertTrue(ciphertext.isNotEmpty())
        assertNotEquals(plaintext.toList(), ciphertext.toList())
    }

    @Test
    fun `encrypt and decrypt roundtrip succeeds for various payload sizes`() {
        val testPayloads = listOf(
            ByteArray(0),
            "Hello, World!".toByteArray(Charsets.UTF_8),
            ByteArray(256) { it.toByte() },
            ByteArray(64 * 1024) { (it % 256).toByte() }, // 64 KB
            ByteArray(1024 * 1024) { (it % 256).toByte() }, // 1 MB
        )

        for (payload in testPayloads) {
            val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(payload)
            val sha256Hex = MLSBlobCrypto.bytesToHex(
                MessageDigest.getInstance("SHA-256").digest(ciphertext)
            )

            val decrypted = MLSBlobCrypto.decrypt(ciphertext, key, iv, sha256Hex)
            assertArrayEquals(payload, decrypted)
        }
    }

    @Test
    fun `decrypt throws IllegalArgumentException on SHA-256 mismatch`() {
        val plaintext = "Secret message".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)
        val fakeHash = "0".repeat(64)

        val exception = assertThrows(IllegalArgumentException::class.java) {
            MLSBlobCrypto.decrypt(ciphertext, key, iv, fakeHash)
        }
        assertTrue(exception.message!!.contains("SHA-256 mismatch"))
    }

    @Test
    fun `decrypt throws exception when ciphertext is tampered even with matched hash`() {
        val plaintext = "Authenticated data".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)

        val tamperedCiphertext = ciphertext.clone()
        if (tamperedCiphertext.isNotEmpty()) {
            tamperedCiphertext[0] = (tamperedCiphertext[0].toInt() xor 0xFF).toByte()
        }

        val tamperedHash = MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(tamperedCiphertext)
        )

        assertThrows(Exception::class.java) {
            MLSBlobCrypto.decrypt(tamperedCiphertext, key, iv, tamperedHash)
        }
    }

    @Test
    fun `decrypt throws exception when key is incorrect`() {
        val plaintext = "Payload with wrong key".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)
        val sha256Hex = MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(ciphertext)
        )

        val wrongKey = key.clone()
        wrongKey[0] = (wrongKey[0].toInt() xor 0xFF).toByte()

        assertThrows(Exception::class.java) {
            MLSBlobCrypto.decrypt(ciphertext, wrongKey, iv, sha256Hex)
        }
    }

    @Test
    fun `decrypt throws exception when iv is incorrect`() {
        val plaintext = "Payload with wrong iv".toByteArray(Charsets.UTF_8)
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)
        val sha256Hex = MLSBlobCrypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(ciphertext)
        )

        val wrongIv = iv.clone()
        wrongIv[0] = (wrongIv[0].toInt() xor 0xFF).toByte()

        assertThrows(Exception::class.java) {
            MLSBlobCrypto.decrypt(ciphertext, key, wrongIv, sha256Hex)
        }
    }

    @Test
    fun `singleton SecureRandom is thread-safe and generates unique keys under concurrent load`() = runBlocking(Dispatchers.Default) {
        val iterations = 500
        val keys = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val ivs = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

        val deferreds = (0 until iterations).map { i ->
            async {
                val plaintext = "Thread safety test $i".toByteArray()
                val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(plaintext)
                keys.add(MLSBlobCrypto.bytesToHex(key))
                ivs.add(MLSBlobCrypto.bytesToHex(iv))
                val sha = MLSBlobCrypto.bytesToHex(MessageDigest.getInstance("SHA-256").digest(ciphertext))
                val decrypted = MLSBlobCrypto.decrypt(ciphertext, key, iv, sha)
                assertArrayEquals(plaintext, decrypted)
            }
        }

        deferreds.awaitAll()
        assertEquals("All generated keys must be unique", iterations, keys.size)
        assertEquals("All generated IVs must be unique", iterations, ivs.size)
    }

    @Test
    fun `bytesToHex produces correct lowercase hex representation`() {
        assertEquals("", MLSBlobCrypto.bytesToHex(byteArrayOf()))
        assertEquals(
            "00010a0f107f80ff",
            MLSBlobCrypto.bytesToHex(
                byteArrayOf(
                    0x00.toByte(),
                    0x01.toByte(),
                    0x0A.toByte(),
                    0x0F.toByte(),
                    0x10.toByte(),
                    0x7F.toByte(),
                    0x80.toByte(),
                    0xFF.toByte(),
                )
            )
        )
    }

    @Test
    fun `hexToBytes correctly parses lowercase and uppercase hex`() {
        assertEquals(0, MLSBlobCrypto.hexToBytes("").size)

        val expected = byteArrayOf(
            0x00.toByte(),
            0x01.toByte(),
            0x0A.toByte(),
            0x0F.toByte(),
            0x10.toByte(),
            0x7F.toByte(),
            0x80.toByte(),
            0xFF.toByte(),
        )

        assertArrayEquals(expected, MLSBlobCrypto.hexToBytes("00010a0f107f80ff"))
        assertArrayEquals(expected, MLSBlobCrypto.hexToBytes("00010A0F107F80FF"))
        assertArrayEquals(expected, MLSBlobCrypto.hexToBytes(" 00010a0f107f80ff "))
    }

    @Test
    fun `bytesToHex and hexToBytes roundtrip all 256 byte values`() {
        val allBytes = ByteArray(256) { it.toByte() }
        val hex = MLSBlobCrypto.bytesToHex(allBytes)
        assertEquals(512, hex.length)
        val roundtrip = MLSBlobCrypto.hexToBytes(hex)
        assertArrayEquals(allBytes, roundtrip)
    }

    @Test
    fun `hexToBytes throws IllegalArgumentException on odd length`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            MLSBlobCrypto.hexToBytes("abc")
        }
        assertTrue(exception.message!!.contains("even length"))
    }

    @Test
    fun `hexToBytes throws IllegalArgumentException on invalid hex character`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            MLSBlobCrypto.hexToBytes("00zz")
        }
        assertTrue(exception.message!!.contains("Invalid hex character"))
    }

    @Test
    fun `base64Encode and base64Decode roundtrip correctly`() {
        val sample = "Catbird MLS secure attachment sample".toByteArray(Charsets.UTF_8)
        val encoded = MLSBlobCrypto.base64Encode(sample)
        val decoded = MLSBlobCrypto.base64Decode(encoded)
        assertArrayEquals(sample, decoded)

        val decodedWithSpaces = MLSBlobCrypto.base64Decode("  $encoded \n ")
        assertArrayEquals(sample, decodedWithSpaces)
    }
}
