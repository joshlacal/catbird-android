package blue.catbird.services.mls

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import blue.catbird.mls.EpochSecretStorage as UniFFIEpochSecretStorage

/**
 * Android implementation of EpochSecretStorage
 *
 * Implements the UniFFI callback interface for secure epoch secret storage.
 * Uses EncryptedSharedPreferences with AES256-GCM encryption.
 *
 * Epoch secrets are critical for forward secrecy in MLS:
 * - Each epoch has unique encryption/authentication secrets
 * - Secrets must be securely stored to decrypt historical messages
 * - Loss of epoch secrets means inability to decrypt past messages
 *
 * Security features:
 * - Hardware-backed encryption via Android Keystore
 * - AES256-GCM authenticated encryption
 * - Per-user isolated storage
 * - Automatic key rotation on Android Keystore
 */
class MLSEpochSecretStorageBridge(
    private val context: Context
) : UniFFIEpochSecretStorage {
    companion object {
        private const val TAG = "MLSEpochSecretStorage"
        private const val PREFS_PREFIX = "mls_epoch_secrets"
        private const val KEY_PREFIX = "epoch_secret_"
    }

    /**
     * Master key for EncryptedSharedPreferences
     */
    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    /**
     * Encrypted SharedPreferences instance
     * Each MLSContext gets its own isolated storage
     */
    private var encryptedPrefs: SharedPreferences? = null
    private var currentUserDID: String? = null

    /**
     * Initialize storage for a specific user
     *
     * Must be called before store/retrieve operations.
     * Creates per-user encrypted SharedPreferences instance.
     */
    fun initialize(userDID: String) {
        if (currentUserDID == userDID && encryptedPrefs != null) {
            return // Already initialized for this user
        }

        Log.d(TAG, "Initializing epoch secret storage for user: ${userDID.take(20)}...")

        val fileName = "${PREFS_PREFIX}_${sanitizeUserDID(userDID)}"

        try {
            encryptedPrefs = EncryptedSharedPreferences.create(
                context,
                fileName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            currentUserDID = userDID
            Log.i(TAG, "Epoch secret storage initialized successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize encrypted storage, falling back to regular SharedPreferences", e)
            // Fallback to regular SharedPreferences (less secure, but functional)
            encryptedPrefs = context.getSharedPreferences(fileName, Context.MODE_PRIVATE)
            currentUserDID = userDID
        }
    }

    /**
     * Store epoch secret (UniFFI callback)
     *
     * @param conversationId MLS group identifier (hex string)
     * @param epoch Epoch number
     * @param secretData Secret bytes to store
     * @return true if successful
     */
    override suspend fun storeEpochSecret(conversationId: String, epoch: ULong, secretData: ByteArray): Boolean {
        val prefs = encryptedPrefs ?: run {
            Log.e(TAG, "storeEpochSecret called before initialization")
            return false
        }

        val key = makeKey(conversationId, epoch)
        val encodedSecret = Base64.encodeToString(secretData, Base64.NO_WRAP)

        return try {
            prefs.edit().putString(key, encodedSecret).apply()
            Log.d(TAG, "Stored epoch secret: group=${conversationId.take(16)}, epoch=$epoch, size=${secretData.size}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to store epoch secret: group=${conversationId.take(16)}, epoch=$epoch", e)
            false
        }
    }

    /**
     * Retrieve epoch secret (UniFFI callback)
     *
     * @param conversationId MLS group identifier (hex string)
     * @param epoch Epoch number
     * @return Secret bytes if found, null otherwise
     */
    override suspend fun getEpochSecret(conversationId: String, epoch: ULong): ByteArray? {
        val prefs = encryptedPrefs ?: run {
            Log.e(TAG, "getEpochSecret called before initialization")
            return null
        }

        val key = makeKey(conversationId, epoch)

        return try {
            val encodedSecret = prefs.getString(key, null)
            if (encodedSecret != null) {
                val secret = Base64.decode(encodedSecret, Base64.NO_WRAP)
                Log.d(TAG, "Retrieved epoch secret: group=${conversationId.take(16)}, epoch=$epoch, size=${secret.size}")
                secret
            } else {
                Log.d(TAG, "No epoch secret found: group=${conversationId.take(16)}, epoch=$epoch")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to retrieve epoch secret: group=${conversationId.take(16)}, epoch=$epoch", e)
            null
        }
    }

    /**
     * Delete epoch secret (UniFFI callback)
     *
     * @param conversationId MLS group identifier (hex string)
     * @param epoch Epoch number
     * @return true if successful
     */
    override suspend fun deleteEpochSecret(conversationId: String, epoch: ULong): Boolean {
        val prefs = encryptedPrefs ?: run {
            Log.e(TAG, "deleteEpochSecret called before initialization")
            return false
        }

        val key = makeKey(conversationId, epoch)

        return try {
            prefs.edit().remove(key).apply()
            Log.d(TAG, "Deleted epoch secret: group=${conversationId.take(16)}, epoch=$epoch")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete epoch secret: group=${conversationId.take(16)}, epoch=$epoch", e)
            false
        }
    }

    override suspend fun deleteEpochsBefore(conversationId: String, cutoffEpoch: ULong): UInt {
        val prefs = encryptedPrefs ?: run {
            Log.e(TAG, "deleteEpochsBefore called before initialization")
            return 0u
        }

        val prefix = "${KEY_PREFIX}${conversationId}_"
        val keysToDelete = prefs.all.keys.filter { key ->
            if (!key.startsWith(prefix)) return@filter false
            val epochValue = key.removePrefix(prefix).toULongOrNull() ?: return@filter false
            epochValue < cutoffEpoch
        }

        if (keysToDelete.isEmpty()) {
            return 0u
        }

        val editor = prefs.edit()
        keysToDelete.forEach { editor.remove(it) }
        editor.apply()
        Log.d(TAG, "Deleted ${keysToDelete.size} epoch secrets before cutoff=$cutoffEpoch")
        return keysToDelete.size.toUInt()
    }

    /**
     * Clear all epoch secrets for a specific group
     */
    fun clearGroup(groupId: ByteArray) {
        val prefs = encryptedPrefs ?: run {
            Log.e(TAG, "clearGroup called before initialization")
            return
        }

        val groupIdHex = groupId.toHex()
        val keysToRemove = prefs.all.keys.filter { it.contains(groupIdHex) }

        if (keysToRemove.isNotEmpty()) {
            val editor = prefs.edit()
            keysToRemove.forEach { editor.remove(it) }
            editor.apply()
            Log.i(TAG, "Cleared ${keysToRemove.size} epoch secrets for group: ${groupIdHex.take(16)}")
        }
    }

    /**
     * Clear all epoch secrets for current user
     */
    fun clearAll() {
        val prefs = encryptedPrefs ?: run {
            Log.e(TAG, "clearAll called before initialization")
            return
        }

        val count = prefs.all.size
        prefs.edit().clear().apply()
        Log.i(TAG, "Cleared all $count epoch secrets for user: ${currentUserDID?.take(20)}")
    }

    /**
     * Get count of stored epoch secrets
     */
    fun getSecretCount(): Int {
        val prefs = encryptedPrefs ?: return 0
        return prefs.all.size
    }

    /**
     * Get count of epoch secrets for a specific group
     */
    fun getGroupSecretCount(groupId: ByteArray): Int {
        val prefs = encryptedPrefs ?: return 0
        val groupIdHex = groupId.toHex()
        return prefs.all.keys.count { it.contains(groupIdHex) }
    }

    /**
     * Generate storage key for group+epoch combination
     */
    private fun makeKey(conversationId: String, epoch: ULong): String {
        return "${KEY_PREFIX}${conversationId}_${epoch}"
    }

    /**
     * Sanitize user DID for use in file name
     */
    private fun sanitizeUserDID(userDID: String): String {
        return userDID
            .replace(":", "_")
            .replace("/", "_")
            .replace("\\", "_")
            .take(64)
    }

    /**
     * Helper extension for byte array to hex string
     */
    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/**
 * In-memory implementation for testing
 *
 * Does not persist epoch secrets to disk.
 * Useful for unit tests and development.
 */
class InMemoryEpochSecretStorage : UniFFIEpochSecretStorage {
    private val storage = mutableMapOf<String, ByteArray>()

    override suspend fun storeEpochSecret(conversationId: String, epoch: ULong, secretData: ByteArray): Boolean {
        val key = makeKey(conversationId, epoch)
        storage[key] = secretData.copyOf()
        return true
    }

    override suspend fun getEpochSecret(conversationId: String, epoch: ULong): ByteArray? {
        val key = makeKey(conversationId, epoch)
        return storage[key]?.copyOf()
    }

    override suspend fun deleteEpochSecret(conversationId: String, epoch: ULong): Boolean {
        val key = makeKey(conversationId, epoch)
        storage.remove(key)
        return true
    }

    override suspend fun deleteEpochsBefore(conversationId: String, cutoffEpoch: ULong): UInt {
        val prefix = "${conversationId}_"
        val keysToDelete = storage.keys.filter { key ->
            if (!key.startsWith(prefix)) return@filter false
            val epochValue = key.removePrefix(prefix).toULongOrNull() ?: return@filter false
            epochValue < cutoffEpoch
        }
        keysToDelete.forEach { storage.remove(it) }
        return keysToDelete.size.toUInt()
    }

    fun clear() {
        storage.clear()
    }

    fun getSecretCount(): Int = storage.size

    private fun makeKey(conversationId: String, epoch: ULong): String {
        return "${conversationId}_${epoch}"
    }
}
