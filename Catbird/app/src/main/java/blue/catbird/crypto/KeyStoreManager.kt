package blue.catbird.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Manages the Android Keystore-backed Master Key for database encryption.
 */
class KeyStoreManager(private val context: Context) {

    companion object {
        private const val MASTER_KEY_ALIAS = "_catbird_mls_master_key_"
        private const val PREFS_FILE = "catbird_secure_prefs"
        private const val KEY_SIZE_BITS = 256
    }

    /**
     * Gets or creates the MasterKey for use with EncryptedSharedPreferences and SQLCipher.
     */
    fun getOrCreateMasterKey(): MasterKey {
        return MasterKey.Builder(context, MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    /**
     * Retrieves the raw bytes of the encryption key for SQLCipher.
     * Note: SQLCipher requires a raw byte array or hex string.
     * Since MasterKey doesn't expose raw bytes directly (it stays in TEE),
     * we typically use EncryptedSharedPreferences to store a random 32-byte key,
     * which IS accessible as bytes, but is wrapped by the MasterKey.
     */
    fun getOrCreateDatabaseKey(): ByteArray {
        val masterKey = getOrCreateMasterKey()

        val sharedPreferences = EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        val keyHex = sharedPreferences.getString("db_key", null)
        if (keyHex != null) {
            return hexStringToByteArray(keyHex)
        }

        // Generate a new random 32-byte key
        val newKey = ByteArray(32)
        java.security.SecureRandom().nextBytes(newKey)
        val newKeyHex = byteArrayToHexString(newKey)

        sharedPreferences.edit()
            .putString("db_key", newKeyHex)
            .apply()

        return newKey
    }

    private fun byteArrayToHexString(bytes: ByteArray): String {
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hexStringToByteArray(s: String): ByteArray {
        val len = s.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(s[i], 16) shl 4) + Character.digit(s[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }
}
