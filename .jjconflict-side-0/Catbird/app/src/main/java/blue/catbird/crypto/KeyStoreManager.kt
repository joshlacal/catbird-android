package blue.catbird.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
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

        // Field-level encryption: content root key lives in a SEPARATE
        // EncryptedSharedPreferences file backed by a SEPARATE MasterKey alias.
        // This keeps the content-root extraction path disjoint from the
        // SQLCipher database key (defense-in-depth).
        private const val CONTENT_ROOT_MASTER_KEY_ALIAS = "_catbird_mls_content_root_master_key_"
        private const val CONTENT_ROOT_PREFS_FILE_PREFIX = "catbird_content_root_prefs_"
        private const val CONTENT_ROOT_ALIAS_PREFIX = "mls_content_root_"
        private const val CONTENT_ROOT_KEY_LENGTH = 32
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

    /**
     * Get or create the content root key for field-level message encryption.
     *
     * This key is per-user (keyed by hashed DID) and lives in a separate
     * EncryptedSharedPreferences file backed by a different MasterKey alias
     * than the SQLCipher database key. Different files == different MasterKey
     * == different extraction paths. Defense-in-depth for the field-level
     * encryption layer (see docs/superpowers/plans/2026-05-10-mls-field-level-encryption.md).
     */
    fun getOrCreateContentRootKey(userDid: String): ByteArray {
        val prefs = openContentRootPrefs(userDid)
        val alias = CONTENT_ROOT_ALIAS_PREFIX + userDid.sha256Hex()
        val existingHex = prefs.getString(alias, null)
        if (existingHex != null) {
            val existing = hexStringToByteArray(existingHex)
            if (existing.size == CONTENT_ROOT_KEY_LENGTH) {
                return existing
            }
        }

        val newKey = ByteArray(CONTENT_ROOT_KEY_LENGTH)
        SecureRandom().nextBytes(newKey)
        prefs.edit()
            .putString(alias, byteArrayToHexString(newKey))
            .apply()
        return newKey
    }

    /**
     * Delete the content root key for the given user. Renders any
     * field-encrypted messages owned by that user undecryptable.
     */
    fun deleteContentRootKey(userDid: String) {
        val prefs = openContentRootPrefs(userDid)
        val alias = CONTENT_ROOT_ALIAS_PREFIX + userDid.sha256Hex()
        prefs.edit().remove(alias).apply()
    }

    private fun getOrCreateContentRootMasterKey(): MasterKey {
        return MasterKey.Builder(context, CONTENT_ROOT_MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    private fun openContentRootPrefs(userDid: String): android.content.SharedPreferences {
        val masterKey = getOrCreateContentRootMasterKey()
        // Per-user file: different DID -> different EncryptedSharedPreferences file.
        val fileName = CONTENT_ROOT_PREFS_FILE_PREFIX + userDid.sha256Hex()
        return EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun String.sha256Hex(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(this.toByteArray(Charsets.UTF_8))
        return byteArrayToHexString(digest)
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
