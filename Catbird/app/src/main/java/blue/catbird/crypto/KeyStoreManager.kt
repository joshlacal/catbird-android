package blue.catbird.crypto

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import blue.catbird.mls.MLSStorageGeneration
import timber.log.Timber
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
        private const val KEY_LENGTH_BYTES = 32
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }

    protected open fun hasKeystoreAlias(alias: String): Boolean {
        return try {
            val keyStore = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            keyStore.containsAlias(alias)
        } catch (e: Throwable) {
            if (e is blue.catbird.mls.MLSStorageInitializationException) throw e
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Failed to query KeyStore for alias $alias",
                e,
            )
        }
    }

    protected open fun sharedPrefsFileExists(fileName: String): Boolean {
        val dataDir = context.applicationInfo?.dataDir?.let { java.io.File(it) } ?: context.filesDir?.parentFile
        val prefsFile = if (dataDir != null) java.io.File(java.io.File(dataDir, "shared_prefs"), "$fileName.xml") else null
        return prefsFile?.exists() == true
    }

    open fun hasSecurePreferencesFor(kind: String, userDid: String? = null): Boolean {
        val fileName = MLSStorageGeneration.databasePrefsName(kind, userDid)
        val hasSharedAlias = hasKeystoreAlias(MASTER_KEY_ALIAS)
        val hasUserXml = sharedPrefsFileExists(fileName)
        return when {
            hasSharedAlias && hasUserXml -> true
            !hasUserXml -> false // MASTER_KEY_ALIAS is intentionally shared; absence of container XML means absent for this account/kind
            else -> throw blue.catbird.mls.MLSStorageInitializationException.MixedState(
                "Partial secure preferences state for $kind (${userDid?.take(16)}): XML exists but MasterKey alias is missing (file=$fileName)"
            )
        }
    }

    open fun hasSecurePreferences(): Boolean =
        hasSecurePreferencesFor(MLSStorageGeneration.KIND_RUST_STATE, null)

    open fun hasContentRootPrefs(userDid: String): Boolean {
        val fileName = MLSStorageGeneration.contentRootPrefsName(userDid)
        val hasSharedAlias = hasKeystoreAlias(CONTENT_ROOT_MASTER_KEY_ALIAS)
        val hasUserXml = sharedPrefsFileExists(fileName)
        return when {
            hasSharedAlias && hasUserXml -> true
            !hasUserXml -> false // Content root master key is intentionally shared; absence of user XML means absent for this user
            else -> throw blue.catbird.mls.MLSStorageInitializationException.MixedState(
                "Partial content root secure store state for ${userDid.take(16)}: XML exists but MasterKey alias is missing (file=$fileName)"
            )
        }
    }
    /**
     * Gets or creates the MasterKey for use with EncryptedSharedPreferences and SQLCipher.
     */
    fun getOrCreateMasterKey(): MasterKey {
        return MasterKey.Builder(context, MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    protected open fun getSecurePreferencesFor(kind: String, userDid: String? = null): SharedPreferences {
        val masterKey = getOrCreateMasterKey()
        val fileName = MLSStorageGeneration.databasePrefsName(kind, userDid)
        return EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    protected open fun getSecurePreferences(): SharedPreferences =
        getSecurePreferencesFor(MLSStorageGeneration.KIND_RUST_STATE, null)

    /**
     * Checks if a database encryption key is present for the given kind and user DID.
     */
    fun hasDatabaseKeyFor(kind: String, userDid: String? = null): Boolean {
        if (!hasSecurePreferencesFor(kind, userDid)) {
            return false
        }
        val prefs = getSecurePreferencesFor(kind, userDid)
        val keyName = MLSStorageGeneration.databaseKeyName(kind, userDid)
        return prefs.contains(keyName)
    }

    fun hasDatabaseKey(userDid: String? = null): Boolean =
        hasDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, userDid)

    /**
     * Retrieves the raw bytes of the encryption key for SQLCipher if present, or null.
     * Fails closed if the key material is invalid length or unreadable.
     */
    fun getDatabaseKeyFor(kind: String, userDid: String? = null): ByteArray? {
        if (!hasSecurePreferencesFor(kind, userDid)) {
            return null
        }
        val prefs = getSecurePreferencesFor(kind, userDid)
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
        getDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, userDid)

    /**
     * Retrieves or atomically creates the encryption key for SQLCipher.
     * Supports per-user DID and resource kind scoping for strict cryptographic tenant isolation.
     */
    @Synchronized
    fun getOrCreateDatabaseKeyFor(kind: String, userDid: String? = null, sessionRevision: Long? = null): ByteArray {
        val normalizedDid = userDid?.let { MLSStorageGeneration.normalizeDid(it) }
        if (normalizedDid != null && sessionRevision != null && sessionRevision != blue.catbird.mls.MLSStorageCoordinator.currentRevision(normalizedDid)) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Stale key request for $kind (${normalizedDid.take(16)}): revision $sessionRevision is obsolete"
            )
        }
        val permitted = normalizedDid != null && sessionRevision != null && blue.catbird.mls.MLSStorageCoordinator.isPermitted(normalizedDid, sessionRevision)
        if (normalizedDid != null && blue.catbird.mls.MLSStorageCoordinator.isTombstoned(normalizedDid) && !permitted) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Account ${normalizedDid.take(16)} is tombstoned/reset; cannot create database key for $kind"
            )
        }
        val existing = getDatabaseKeyFor(kind, userDid)
        if (existing != null) return existing

        val prefs = getSecurePreferencesFor(kind, userDid)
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

        val committed = prefs.edit()
            .putString(keyName, newKeyHex)
            .commit()
        if (!committed) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Failed to commit database key for $keyName to SharedPreferences"
            )
        }
        return newKey
    }

    @Synchronized
    fun getOrCreateDatabaseKey(userDid: String? = null): ByteArray =
        getOrCreateDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, userDid)

    /**
     * Deletes the database encryption key container for a specific resource kind and user DID.
     */
    fun deleteDatabaseKeyFor(kind: String, userDid: String? = null): Boolean {
        val fileName = MLSStorageGeneration.databasePrefsName(kind, userDid)
        return context.deleteSharedPreferences(fileName)
    }

    fun deleteDatabaseKey(userDid: String? = null): Boolean {
        val rustDeleted = deleteDatabaseKeyFor(MLSStorageGeneration.KIND_RUST_STATE, userDid)
        val roomDeleted = deleteDatabaseKeyFor(MLSStorageGeneration.KIND_ROOM_DB, userDid)
        return rustDeleted && roomDeleted
    }
    /**
     * Checks if a content root key is present for the given user DID.
     */
    fun hasContentRootKey(userDid: String): Boolean {
        if (!hasContentRootPrefs(userDid)) {
            return false
        }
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
    fun getOrCreateContentRootKey(userDid: String, sessionRevision: Long? = null): ByteArray {
        val normalizedDid = MLSStorageGeneration.normalizeDid(userDid)
        if (sessionRevision != null && sessionRevision != blue.catbird.mls.MLSStorageCoordinator.currentRevision(normalizedDid)) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Stale content root key request for ${normalizedDid.take(16)}: revision $sessionRevision is obsolete"
            )
        }
        val permitted = sessionRevision != null && blue.catbird.mls.MLSStorageCoordinator.isPermitted(normalizedDid, sessionRevision)
        if (blue.catbird.mls.MLSStorageCoordinator.isTombstoned(normalizedDid) && !permitted) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Account ${normalizedDid.take(16)} is tombstoned/reset; cannot create content root key"
            )
        }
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
        val committed = prefs.edit()
            .putString(alias, byteArrayToHexString(newKey))
            .commit()
        if (!committed) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Failed to commit content root key for $alias to SharedPreferences"
            )
        }
        return newKey
    }

    /**
     * Delete the content root key for the given user.
     */
    fun deleteContentRootKey(userDid: String): Boolean {
        val fileName = MLSStorageGeneration.contentRootPrefsName(userDid)
        return context.deleteSharedPreferences(fileName)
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
        if (s.length % 2 != 0 || s.any { Character.digit(it, 16) < 0 }) {
            throw blue.catbird.mls.MLSStorageInitializationException.UnreadableState(
                "Invalid hex key encoding (length=${s.length})"
            )
        }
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
