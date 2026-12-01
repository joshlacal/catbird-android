package blue.catbird.petrel

import android.util.Log
import blue.catbird.petrel.core.crypto.ATProtoCrypto
import blue.catbird.petrel.core.crypto.ATProtoCurve
import javax.crypto.KeyAgreement
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** Runs Petrel's K-256 (libsecp256k1 JNI) and P-256 (Conscrypt JCA) crypto on a real ART runtime. */
@RunWith(AndroidJUnit4::class)
class PetrelCryptoDeviceTest {
    private val message = "petrel on android".toByteArray()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun k256GenerateSignVerify() {
        val kp = ATProtoCrypto.generateKeyPair(ATProtoCurve.K256)
        val sig = kp.sign(message)
        assertEquals(64, sig.size)
        assertTrue(ATProtoCrypto.isLowS(sig, ATProtoCurve.K256))
        assertTrue(kp.publicKey.verify(message, sig))
        assertFalse(kp.publicKey.verify("other".toByteArray(), sig))
        assertTrue(ATProtoCrypto.verify(kp.toDidKey(), message, sig))
    }

    @Test
    fun k256ScalarOneYieldsGenerator() {
        val one = ByteArray(32).also { it[31] = 1 }
        val kp = ATProtoCrypto.keyPairFromPrivateBytes(ATProtoCurve.K256, one)
        val pub = kp.publicKey.compressedBytes
        assertEquals("0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", hex(pub))
    }

    @Test
    fun k256Rfc6979Deterministic() {
        val kp = ATProtoCrypto.generateKeyPair(ATProtoCurve.K256)
        val a = kp.sign(message)
        val b = kp.sign(message)
        assertEquals(64, a.size)
        assertArrayEquals(a, b)
        assertTrue(ATProtoCrypto.isLowS(a, ATProtoCurve.K256))
        val imported = ATProtoCrypto.keyPairFromPrivateBytes(ATProtoCurve.K256, kp.privateKeyBytes)
        assertArrayEquals(a, imported.sign(message))
    }

    @Test
    fun p256GenerateSignVerify() {
        val kp = ATProtoCrypto.generateKeyPair(ATProtoCurve.P256)
        val sig = kp.sign(message)
        assertEquals(64, sig.size)
        assertTrue(ATProtoCrypto.isLowS(sig, ATProtoCurve.P256))
        assertTrue(kp.publicKey.verify(message, sig))
        assertFalse(kp.publicKey.verify("other".toByteArray(), sig))
    }

    @Test
    fun p256ImportRoundTripsDidKey() {
        val kp = ATProtoCrypto.generateKeyPair(ATProtoCurve.P256)
        val imported = ATProtoCrypto.keyPairFromPrivateBytes(ATProtoCurve.P256, kp.privateKeyBytes)
        assertEquals(kp.toDidKey(), imported.toDidKey())
        assertTrue(kp.publicKey.verify(message, imported.sign(message)))
        val provider = KeyAgreement.getInstance("ECDH").provider
        Log.i("PetrelCryptoDeviceTest", "ECDH provider=${provider.name} ${provider.version}; ABI=${android.os.Build.SUPPORTED_ABIS.joinToString()}; sdk=${android.os.Build.VERSION.SDK_INT}")
    }
}
