package blue.catbird.crypto

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import timber.log.Timber
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Manages the Android Keystore-backed Master Key for database and content-root encryption.
 */
open class KeyStoreManager(private val context: Context) {

    companion object {
        const val MASTER_KEY_ALIAS = "_catbird_mls_master_key_"
        const val PREFS_FILE = "catbird_secure_prefs"
        private const val CONTENT_ROOT_MASTER_KEY_ALIAS = "_catbird_mls_content_root_master_key_"
        private const val CONTENT_ROOT_PREFS_FILE_PREFIX = "catbird_content_root_prefs_"
        private const val CONTENT_ROOT_ALIAS_PREFIX = "mls_content_root_"
        private const val KEY_LENGTH_BYTES = 32
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }

    /**
     * Gets or creates the MasterKey for use with EncryptedSharedPreferences and SQLCipher.
     */
    fun getOrCreateMasterKey(): MasterKey {
        return MasterKey.Builder(context, MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    protected open fun getSecurePreferences(): SharedPreferences {
        return try {
            val masterKey = getOrCreateMasterKey()
            EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to open EncryptedSharedPreferences, resetting corrupted secure prefs")
            context.deleteSharedPreferences(PREFS_FILE)
            val masterKey = getOrCreateMasterKey()
            EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
    }

    /**
     * Retrieves the raw bytes of the encryption key for SQLCipher.
     * Supports optional per-user DID scoping for strict cryptographic tenant isolation.
     */
    fun getOrCreateDatabaseKey(userDid: String? = null): ByteArray {
        val prefs = getSecurePreferences()
        val keyName = if (userDid != null) "db_key_${userDid.sha256Hex()}" else "db_key"
        val keyHex = prefs.getString(keyName, null)
        if (keyHex != null) {
            val bytes = hexStringToByteArray(keyHex)
            if (bytes.size == KEY_LENGTH_BYTES) return bytes
        }

        // Generate a new random 32-byte key
        val newKey = ByteArray(KEY_LENGTH_BYTES)
        SecureRandom().nextBytes(newKey)
        val newKeyHex = byteArrayToHexString(newKey)

        prefs.edit()
            .putString(keyName, newKeyHex)
            .apply()

        return newKey
    }

    /**
     * Deletes the database encryption key for a specific user DID.
     */
    fun deleteDatabaseKey(userDid: String? = null) {
        val prefs = getSecurePreferences()
        val keyName = if (userDid != null) "db_key_${userDid.sha256Hex()}" else "db_key"
        prefs.edit().remove(keyName).apply()
    }

    /**
     * Permanently deletes the Keystore Master Key and secure preferences.
     */
    fun deleteMasterKey() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(MASTER_KEY_ALIAS)
            }
            if (keyStore.containsAlias(CONTENT_ROOT_MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(CONTENT_ROOT_MASTER_KEY_ALIAS)
            }
            context.deleteSharedPreferences(PREFS_FILE)
        } catch (e: Exception) {
            Timber.e(e, "Error wiping Keystore Master Keys")
        }
    }

    /**
     * Get or create the content root key for field-level message encryption.
     *
     * This key is per-user (keyed by hashed DID) and lives in a separate
     * EncryptedSharedPreferences file backed by a different MasterKey alias
     * than the SQLCipher database key.
     */
    fun getOrCreateContentRootKey(userDid: String): ByteArray {
        val prefs = openContentRootPrefs(userDid)
        val alias = CONTENT_ROOT_ALIAS_PREFIX + userDid.sha256Hex()
        val existingHex = prefs.getString(alias, null)
        if (existingHex != null) {
            val existing = hexStringToByteArray(existingHex)
            if (existing.size == KEY_LENGTH_BYTES) {
                return existing
            }
        }

        val newKey = ByteArray(KEY_LENGTH_BYTES)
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

    protected open fun openContentRootPrefs(userDid: String): SharedPreferences {
        return try {
            val masterKey = getOrCreateContentRootMasterKey()
            val fileName = CONTENT_ROOT_PREFS_FILE_PREFIX + userDid.sha256Hex()
            EncryptedSharedPreferences.create(
                context,
                fileName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            val fileName = CONTENT_ROOT_PREFS_FILE_PREFIX + userDid.sha256Hex()
            Timber.e(e, "Failed to open content root prefs, resetting $fileName")
            context.deleteSharedPreferences(fileName)
            val masterKey = getOrCreateContentRootMasterKey()
            EncryptedSharedPreferences.create(
                context,
                fileName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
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
