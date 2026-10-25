package blue.catbird

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.mls.CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION
import blue.catbird.mls.CATBIRD_MLS_SOURCE_REVISION
import blue.catbird.mls.MlsException
import blue.catbird.mls.mlsDecryptMetadataBlob
import blue.catbird.mls.mlsEncryptMetadataBlob
import blue.catbird.mls.securityStorageCapabilitiesVersion
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the packaged JNI library and generated Kotlin together, without an account or database. */
@RunWith(AndroidJUnit4::class)
class NativeDependencyCompatibilityTest {
    @Test
    fun regeneratedNativeLibraryLoadsAndAuthenticatesMetadata() {
        assertTrue(
            "Native dependency qualification requires a recorded source revision",
            CATBIRD_MLS_SOURCE_REVISION.matches(Regex("[0-9a-f]{40}")),
        )

        // The first call loads JNI and validates UniFFI API checksums.
        val capabilities = securityStorageCapabilitiesVersion().toInt()
        assertEquals(CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION, capabilities)

        // Disposable, public fixture bytes: never an account, group, or persisted key.
        val key = ByteArray(32) { it.toByte() }
        val groupId = "0123456789abcdef".repeat(4)
        val epoch = 7uL
        val metadataVersion = 3uL
        val plaintext =
            """{"version":1,"title":"Dependency compatibility","description":"Device JNI fixture"}"""
                .toByteArray(Charsets.UTF_8)
        val ciphertext = mlsEncryptMetadataBlob(key, groupId, epoch, metadataVersion, plaintext)
        assertTrue("Ciphertext includes the nonce and authentication tag", ciphertext.size > plaintext.size)
        assertArrayEquals(
            plaintext,
            mlsDecryptMetadataBlob(key, groupId, epoch, metadataVersion, ciphertext),
        )

        val tampered = ciphertext.copyOf().also { bytes ->
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        }
        assertThrows(MlsException::class.java) {
            mlsDecryptMetadataBlob(key, groupId, epoch, metadataVersion, tampered)
        }
        assertThrows(MlsException::class.java) {
            mlsDecryptMetadataBlob(key, groupId, epoch + 1uL, metadataVersion, ciphertext)
        }
        Log.i(
            "DependencyNative",
            "PASS source=$CATBIRD_MLS_SOURCE_REVISION capabilities=$capabilities " +
                "abis=${Build.SUPPORTED_ABIS.joinToString()} roundTrip=true tamperRejected=true epochRejected=true",
        )
    }
}
