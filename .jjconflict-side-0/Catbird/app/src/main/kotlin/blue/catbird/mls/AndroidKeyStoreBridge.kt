package blue.catbird.mls

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Clean-slate Android Keystore bridge implementing both [PlatformKeyStore]
 * (foreground SDK) and [PushKeystore] (background FCM wake path).
 *
 * Wraps per-account 32-byte `sqlite3mc` keys, MLS signature keypairs, and
 * short-lived `chat-dpop` tokens with a non-exportable 256-bit AES-GCM hardware
 * wrapping key in Android Keystore, keyed strictly by `sha256(normalized_did)`.
 */
@Singleton
class AndroidKeyStoreBridge private constructor(
    private val keyValueStore: KeyValueStore,
    private val wrappingKeyProvider: () -> SecretKey,
    private val clockMs: () -> Long,
) : PlatformKeyStore, PushKeystore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        keyValueStore = SharedPrefsStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        ),
        wrappingKeyProvider = { getOrCreateAndroidKeyStoreKey() },
        clockMs = System::currentTimeMillis,
    )

    private val lock = Any()
    private val secureRandom = SecureRandom()

    override fun loadOrCreateDbKey(accountDidHash: String): ByteArray = synchronized(lock) {
        val normalized = normalizeHash(accountDidHash)
        val prefKey = "$PREFIX_DB_KEY$normalized"
        val aad = "db:$normalized".toByteArray(Charsets.UTF_8)
        keyValueStore.getString(prefKey)?.let { encoded ->
            return@synchronized unwrapBytes(encoded, aad)
        }
        val freshKey = ByteArray(DB_KEY_BYTES).also(secureRandom::nextBytes)
        keyValueStore.putString(prefKey, wrapBytes(freshKey, aad))
        freshKey
    }

    override fun loadDbKey(accountDidHash: String): ByteArray = synchronized(lock) {
        val normalized = normalizeHash(accountDidHash)
        val prefKey = "$PREFIX_DB_KEY$normalized"
        val encoded = keyValueStore.getString(prefKey)
            ?: throw MlsException.StorageFailed("No wrapped DB key stored for account hash $normalized")
        unwrapBytes(encoded, "db:$normalized".toByteArray(Charsets.UTF_8))
    }

    override fun loadSignatureKeypair(keyId: String): ByteArray? = synchronized(lock) {
        val prefKey = "$PREFIX_SIG_KEY$keyId"
        val encoded = keyValueStore.getString(prefKey) ?: return@synchronized null
        runCatching { unwrapBytes(encoded, "sig:$keyId".toByteArray(Charsets.UTF_8)) }.getOrNull()
    }

    override fun storeSignatureKeypair(keyId: String, keypairBytes: ByteArray) = synchronized(lock) {
        val prefKey = "$PREFIX_SIG_KEY$keyId"
        keyValueStore.putString(
            prefKey,
            wrapBytes(keypairBytes, "sig:$keyId".toByteArray(Charsets.UTF_8)),
        )
    }

    override fun deleteAccountKeys(accountDidHash: String) = synchronized(lock) {
        val normalized = normalizeHash(accountDidHash)
        keyValueStore.remove("$PREFIX_DB_KEY$normalized")
        keyValueStore.remove("$PREFIX_DPOP_TOKEN$normalized")
        keyValueStore.remove("$PREFIX_DPOP_EXPIRES$normalized")
        val matchingSigKeys = keyValueStore.allKeys().filter { key ->
            key.startsWith(PREFIX_SIG_KEY) && key.removePrefix(PREFIX_SIG_KEY).contains(normalized)
        }
        for (sigKey in matchingSigKeys) {
            keyValueStore.remove(sigKey)
        }
    }

    /**
     * `I10`: Returns the cached short-lived `chat-dpop` JWT iff unexpired;
     * never attempts an OAuth refresh inside the push or keystore layer.
     */
    override fun loadCachedChatDpopToken(accountDidHash: String): String? = synchronized(lock) {
        val normalized = normalizeHash(accountDidHash)
        val expiresStr = keyValueStore.getString("$PREFIX_DPOP_EXPIRES$normalized") ?: return@synchronized null
        val expiresAtMs = expiresStr.toLongOrNull() ?: return@synchronized null
        if (expiresAtMs <= clockMs()) {
            keyValueStore.remove("$PREFIX_DPOP_TOKEN$normalized")
            keyValueStore.remove("$PREFIX_DPOP_EXPIRES$normalized")
            return@synchronized null
        }
        val wrappedToken = keyValueStore.getString("$PREFIX_DPOP_TOKEN$normalized") ?: return@synchronized null
        runCatching {
            unwrapBytes(wrappedToken, "dpop:$normalized".toByteArray(Charsets.UTF_8)).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    override fun storeCachedChatDpopToken(
        accountDidHash: String,
        token: String,
        expiresAtMs: Long,
    ) = synchronized(lock) {
        val normalized = normalizeHash(accountDidHash)
        val wrapped = wrapBytes(
            token.toByteArray(Charsets.UTF_8),
            "dpop:$normalized".toByteArray(Charsets.UTF_8),
        )
        keyValueStore.putString("$PREFIX_DPOP_TOKEN$normalized", wrapped)
        keyValueStore.putString("$PREFIX_DPOP_EXPIRES$normalized", expiresAtMs.toString())
    }

    private fun wrapBytes(plaintext: ByteArray, aad: ByteArray): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKeyProvider())
        val iv = cipher.iv ?: throw MlsException.StorageFailed("Cipher did not generate GCM IV")
        if (iv.isEmpty() || iv.size > 64) {
            throw MlsException.StorageFailed("Unexpected GCM IV length: ${iv.size}")
        }
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteBuffer.allocate(1 + iv.size + ciphertext.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(ciphertext)
            .array()
        return Base64.getEncoder().encodeToString(combined)
    }

    private fun unwrapBytes(encoded: String, aad: ByteArray): ByteArray {
        val combined = Base64.getDecoder().decode(encoded)
        if (combined.size <= 1) {
            throw MlsException.StorageFailed("Corrupt wrapped keystore entry")
        }
        val ivLen = combined[0].toInt() and 0xFF
        if (ivLen <= 0 || ivLen > 64 || combined.size <= 1 + ivLen) {
            throw MlsException.StorageFailed("Corrupt wrapped keystore IV length")
        }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKeyProvider(), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return runCatching { cipher.doFinal(ciphertext) }.getOrElse { err ->
            throw MlsException.StorageFailed("AES-GCM unwrap failed: ${err.message}")
        }
    }

    private fun normalizeHash(accountDidHash: String): String = accountDidHash.trim().lowercase()

    internal interface KeyValueStore {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
        fun remove(key: String)
        fun allKeys(): Set<String>
    }

    private class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String) {
            prefs.edit().putString(key, value).commit()
        }
        override fun remove(key: String) {
            prefs.edit().remove(key).commit()
        }
        override fun allKeys(): Set<String> = prefs.all.keys.toSet()
    }

    private class InMemoryStore : KeyValueStore {
        private val map = LinkedHashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun allKeys(): Set<String> = map.keys.toSet()
    }

    companion object {
        private const val PREFS_NAME = "catbird_mls_keystore_v2"
        private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val WRAPPING_KEY_ALIAS = "catbird_mls_keystore_wrap_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val DB_KEY_BYTES = 32
        private const val GCM_TAG_BITS = 128

        private const val PREFIX_DB_KEY = "db_key:"
        private const val PREFIX_SIG_KEY = "sig_key:"
        private const val PREFIX_DPOP_TOKEN = "dpop_token:"
        private const val PREFIX_DPOP_EXPIRES = "dpop_exp:"

        fun inMemoryForTesting(
            wrappingKey: SecretKey,
            clockMs: () -> Long = System::currentTimeMillis,
        ): AndroidKeyStoreBridge = AndroidKeyStoreBridge(
            keyValueStore = InMemoryStore(),
            wrappingKeyProvider = { wrappingKey },
            clockMs = clockMs,
        )

        private fun getOrCreateAndroidKeyStoreKey(): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
            (ks.getKey(WRAPPING_KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE_PROVIDER,
            )
            val spec = KeyGenParameterSpec.Builder(
                WRAPPING_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }
}
