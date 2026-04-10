package blue.catbird.services.mls

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages secure storage using Android Keystore.
 *
 * Responsibilities:
 * 1. Manage the SQLCipher key (32 bytes) used to encrypt the SQLite database.
 *    - This key is generated once, encrypted with a key in the Android Keystore, and stored in SharedPreferences.
 * 2. Manage the Identity Key (SignatureKeyPair) used for MLS identity.
 *    - This key is stored securely to allow "Easy Rejoin" after app reinstallation.
 */
class SecureStorage(private val context: Context, private val userDID: String) {

    companion object {
        private const val TAG = "SecureStorage"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS_PREFIX = "catbird_mls_key_"
        private const val PREFS_NAME = "secure_storage_prefs"
        private const val SQLCIPHER_KEY_PREF = "sqlcipher_key_"
        private const val IDENTITY_KEY_PREF = "identity_key_"
        private const val KEYCHAIN_VALUE_PREF = "keychain_value_"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val SQLCIPHER_KEY_SIZE = 32
    }

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply {
        load(null)
    }

    private val keyAlias = "$KEY_ALIAS_PREFIX$userDID"
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Gets or creates the 32-byte SQLCipher key.
     * The key is generated if it doesn't exist, encrypted with Android Keystore, and returned as a hex string.
     */
    fun getSqlCipherKey(): String {
        val prefKey = "$SQLCIPHER_KEY_PREF$userDID"
        val encryptedKey = prefs.getString(prefKey, null)

        return if (encryptedKey != null) {
            try {
                val decryptedBytes = decrypt(encryptedKey)
                decryptedBytes.toHex()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decrypt SQLCipher key, generating new one", e)
                generateAndStoreSqlCipherKey(prefKey)
            }
        } else {
            generateAndStoreSqlCipherKey(prefKey)
        }
    }

    private fun generateAndStoreSqlCipherKey(prefKey: String): String {
        val rawKey = ByteArray(SQLCIPHER_KEY_SIZE)
        SecureRandom().nextBytes(rawKey)
        
        val encryptedString = encrypt(rawKey)
        prefs.edit().putString(prefKey, encryptedString).apply()
        
        return rawKey.toHex()
    }

    /**
     * Stores the Identity Key (SignatureKeyPair) bytes.
     */
    fun storeIdentityKey(keyBytes: ByteArray) {
        val prefKey = "$IDENTITY_KEY_PREF$userDID"
        val encryptedString = encrypt(keyBytes)
        prefs.edit().putString(prefKey, encryptedString).apply()
        Log.i(TAG, "Stored identity key for $userDID")
    }

    /**
     * Retrieves the Identity Key (SignatureKeyPair) bytes.
     * Returns null if not found.
     */
    fun getIdentityKey(): ByteArray? {
        val prefKey = "$IDENTITY_KEY_PREF$userDID"
        val encryptedKey = prefs.getString(prefKey, null) ?: return null

        return try {
            decrypt(encryptedKey)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt identity key", e)
            null
        }
    }

    /**
     * Store an arbitrary keychain value for Rust callbacks.
     */
    fun writeKeychainValue(key: String, value: ByteArray) {
        val prefKey = keychainPrefKey(key)
        val encryptedString = encrypt(value)
        prefs.edit().putString(prefKey, encryptedString).apply()
    }

    /**
     * Read an arbitrary keychain value for Rust callbacks.
     */
    fun readKeychainValue(key: String): ByteArray? {
        val prefKey = keychainPrefKey(key)
        val encryptedValue = prefs.getString(prefKey, null) ?: return null
        return try {
            decrypt(encryptedValue)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt keychain value for key=$key", e)
            null
        }
    }

    /**
     * Delete an arbitrary keychain value for Rust callbacks.
     */
    fun deleteKeychainValue(key: String) {
        prefs.edit().remove(keychainPrefKey(key)).apply()
    }

    private fun getMasterKey(): SecretKey {
        return if (keyStore.containsAlias(keyAlias)) {
            keyStore.getKey(keyAlias, null) as SecretKey
        } else {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val keyGenParameterSpec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
            keyGenerator.init(keyGenParameterSpec)
            keyGenerator.generateKey()
        }
    }

    private fun encrypt(data: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getMasterKey())
        val iv = cipher.iv
        val encryptedBytes = cipher.doFinal(data)
        
        // Combine IV and encrypted data
        val combined = ByteArray(iv.size + encryptedBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encryptedBytes, 0, combined, iv.size, encryptedBytes.size)
        
        return Base64.encodeToString(combined, Base64.DEFAULT)
    }

    private fun decrypt(encryptedString: String): ByteArray {
        val combined = Base64.decode(encryptedString, Base64.DEFAULT)
        
        // Extract IV (GCM IV size is usually 12 bytes)
        val iv = ByteArray(12)
        System.arraycopy(combined, 0, iv, 0, 12)
        
        val encryptedBytes = ByteArray(combined.size - 12)
        System.arraycopy(combined, 12, encryptedBytes, 0, encryptedBytes.size)
        
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, getMasterKey(), spec)
        
        return cipher.doFinal(encryptedBytes)
    }

    private fun keychainPrefKey(key: String): String {
        val encodedKey = Base64.encodeToString(
            key.toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP
        )
        return "$KEYCHAIN_VALUE_PREF${userDID}_$encodedKey"
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
