package blue.catbird.crypto

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import blue.catbird.mls.MLSStorageGeneration
import timber.log.Timber
import java.security.KeyStore
import java.security.SecureRandom
/**
 * Manages the Android Keystore-backed Master Key for database and content-root encryption
 * in the OpenMLS 0.9 clean storage generation.
 */
open class KeyStoreManager(private val context: Context) {

    companion object {
        const val KEY_SUFFIX = MLSStorageGeneration.KEY_SUFFIX
        const val MASTER_KEY_ALIAS = MLSStorageGeneration.MASTER_KEY_ALIAS
        const val PREFS_FILE = MLSStorageGeneration.SECURE_PREFS_FILE
        const val CONTENT_ROOT_MASTER_KEY_ALIAS = MLSStorageGeneration.CONTENT_ROOT_MASTER_KEY_ALIAS
        const val KEYCHAIN_MASTER_KEY_ALIAS = MLSStorageGeneration.KEYCHAIN_MASTER_KEY_ALIAS
        const val CREDENTIALS_MASTER_KEY_ALIAS = MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS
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
        val masterKey = getOrCreateMasterKey()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /**
     * Checks if a database encryption key is present for the given kind and user DID.
     */
    fun hasDatabaseKey(kind: String, userDid: String? = null): Boolean {
        val prefs = getSecurePreferences()
        val keyName = MLSStorageGeneration.databaseKeyName(kind, userDid)
        return prefs.contains(keyName)
    }

    fun hasDatabaseKey(userDid: String? = null): Boolean =
        hasDatabaseKey(MLSStorageGeneration.KIND_RUST_STATE, userDid)

    /**
     * Retrieves the raw bytes of the encryption key for SQLCipher if present, or null.
     * Fails closed if the key material is invalid length or unreadable.
     */
    fun getDatabaseKey(kind: String, userDid: String? = null): ByteArray? {
        val prefs = getSecurePreferences()
        val keyName = MLSStorageGeneration.databaseKeyName(kind, userDid)
        val keyHex = prefs.getString(keyName, null) ?: return null
        val bytes = hexStringToByteArray(keyHex)
        if (bytes.size != KEY_LENGTH_BYTES) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Invalid database key length: ${bytes.size}"
            )
        }
        return bytes
    }

    fun getDatabaseKey(userDid: String? = null): ByteArray? =
        getDatabaseKey(MLSStorageGeneration.KIND_RUST_STATE, userDid)

    /**
     * Retrieves or atomically creates the encryption key for SQLCipher.
     * Supports per-user DID and resource kind scoping for strict cryptographic tenant isolation.
     */
    @Synchronized
    fun getOrCreateDatabaseKey(kind: String, userDid: String? = null): ByteArray {
        val existing = getDatabaseKey(kind, userDid)
        if (existing != null) return existing

        val prefs = getSecurePreferences()
        val keyName = MLSStorageGeneration.databaseKeyName(kind, userDid)
        if (prefs.contains(keyName)) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Corrupt database key entry for $keyName"
            )
        }

        // Generate a new random 32-byte key
        val newKey = ByteArray(KEY_LENGTH_BYTES)
        SecureRandom().nextBytes(newKey)
        val newKeyHex = byteArrayToHexString(newKey)

        prefs.edit()
            .putString(keyName, newKeyHex)
            .commit()

        return newKey
    }

    @Synchronized
    fun getOrCreateDatabaseKey(userDid: String? = null): ByteArray =
        getOrCreateDatabaseKey(MLSStorageGeneration.KIND_RUST_STATE, userDid)

    /**
     * Deletes the database encryption key for a specific resource kind and user DID.
     */
    fun deleteDatabaseKey(kind: String, userDid: String? = null) {
        val prefs = getSecurePreferences()
        val keyName = MLSStorageGeneration.databaseKeyName(kind, userDid)
        prefs.edit().remove(keyName).commit()
    }

    /**
     * Deletes both Rust and Room database encryption keys for the given user DID.
     */
    fun deleteDatabaseKey(userDid: String? = null) {
        deleteDatabaseKey(MLSStorageGeneration.KIND_RUST_STATE, userDid)
        deleteDatabaseKey(MLSStorageGeneration.KIND_ROOM_DB, userDid)
    }
    /**
     * Permanently deletes the clean generation Keystore Master Keys and secure preferences.
     * Never touches legacy keys or preferences.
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
            if (keyStore.containsAlias(KEYCHAIN_MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(KEYCHAIN_MASTER_KEY_ALIAS)
            }
            if (keyStore.containsAlias(CREDENTIALS_MASTER_KEY_ALIAS)) {
                keyStore.deleteEntry(CREDENTIALS_MASTER_KEY_ALIAS)
            }
            context.deleteSharedPreferences(PREFS_FILE)
        } catch (e: Exception) {
            Timber.e(e, "Error wiping Keystore Master Keys")
        }
    }

    /**
     * Checks if a content root key is present for the given user DID.
     */
    fun hasContentRootKey(userDid: String): Boolean {
        val prefs = openContentRootPrefs(userDid)
        val alias = MLSStorageGeneration.contentRootKeyAlias(userDid)
        return prefs.contains(alias)
    }

    /**
     * Retrieves the raw content root key bytes if present, or null.
     * Fails closed if the key material is invalid length or unreadable.
     */
    fun getContentRootKey(userDid: String): ByteArray? {
        val prefs = openContentRootPrefs(userDid)
        val alias = MLSStorageGeneration.contentRootKeyAlias(userDid)
        val keyHex = prefs.getString(alias, null) ?: return null
        val bytes = hexStringToByteArray(keyHex)
        if (bytes.size != KEY_LENGTH_BYTES) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Invalid content root key length: ${bytes.size}"
            )
        }
        return bytes
    }

    /**
     * Get or create the content root key for field-level message encryption.
     *
     * This key is per-user (keyed by hashed DID) and lives in a separate
     * EncryptedSharedPreferences file backed by a dedicated MasterKey alias.
     */
    @Synchronized
    fun getOrCreateContentRootKey(userDid: String): ByteArray {
        val existing = getContentRootKey(userDid)
        if (existing != null) return existing

        val prefs = openContentRootPrefs(userDid)
        val alias = MLSStorageGeneration.contentRootKeyAlias(userDid)
        if (prefs.contains(alias)) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Corrupt content root key entry for $alias"
            )
        }

        val newKey = ByteArray(KEY_LENGTH_BYTES)
        SecureRandom().nextBytes(newKey)
        prefs.edit()
            .putString(alias, byteArrayToHexString(newKey))
            .commit()
        return newKey
    }

    /**
     * Delete the content root key for the given user.
     */
    fun deleteContentRootKey(userDid: String) {
        val fileName = MLSStorageGeneration.contentRootPrefsName(userDid)
        context.deleteSharedPreferences(fileName)
    }

    private fun getOrCreateContentRootMasterKey(): MasterKey {
        return MasterKey.Builder(context, CONTENT_ROOT_MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    protected open fun openContentRootPrefs(userDid: String): SharedPreferences {
        val masterKey = getOrCreateContentRootMasterKey()
        val fileName = MLSStorageGeneration.contentRootPrefsName(userDid)
        return EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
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
