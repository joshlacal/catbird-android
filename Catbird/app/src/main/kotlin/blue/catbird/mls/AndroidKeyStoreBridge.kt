package blue.catbird.mls

import android.annotation.SuppressLint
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

data class PendingRecoveryMaterial(
    val generation: ULong,
    val replacementRecoveryCode: String?,
    val rekeyedPasskeyCount: Int,
)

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
) : PlatformKeyStore,
    PushKeystore {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        keyValueStore =
            SharedPrefsStore(
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            ),
        wrappingKeyProvider = { getOrCreateAndroidKeyStoreKey() },
        clockMs = System::currentTimeMillis,
    )

    private val lock = Any()
    private val secureRandom = SecureRandom()

    override fun loadOrCreateDbKey(accountDidHash: String): ByteArray =
        synchronized(lock) {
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

    override fun loadDbKey(accountDidHash: String): ByteArray =
        synchronized(lock) {
            val normalized = normalizeHash(accountDidHash)
            val prefKey = "$PREFIX_DB_KEY$normalized"
            val encoded =
                keyValueStore.getString(prefKey)
                    ?: throw MlsException.StorageFailed("No wrapped DB key stored for account hash $normalized")
            unwrapBytes(encoded, "db:$normalized".toByteArray(Charsets.UTF_8))
        }

    override fun loadSignatureKeypair(keyId: String): ByteArray? =
        synchronized(lock) {
            val prefKey = "$PREFIX_SIG_KEY$keyId"
            val encoded = keyValueStore.getString(prefKey) ?: return@synchronized null
            runCatching { unwrapBytes(encoded, "sig:$keyId".toByteArray(Charsets.UTF_8)) }.getOrNull()
        }

    override fun storeSignatureKeypair(
        keyId: String,
        keypairBytes: ByteArray,
    ) = synchronized(lock) {
        val prefKey = "$PREFIX_SIG_KEY$keyId"
        keyValueStore.putString(
            prefKey,
            wrapBytes(keypairBytes, "sig:$keyId".toByteArray(Charsets.UTF_8)),
        )
    }

    override fun deleteAccountKeys(accountDidHash: String) =
        synchronized(lock) {
            val normalized = normalizeHash(accountDidHash)
            keyValueStore.remove("$PREFIX_DB_KEY$normalized")
            keyValueStore.remove("$PREFIX_DPOP_TOKEN$normalized")
            keyValueStore.remove("$PREFIX_DPOP_EXPIRES$normalized")
            keyValueStore.remove("$PREFIX_ACCOUNT_DID$normalized")
            keyValueStore.remove("$PREFIX_RECOVERY_MATERIAL$normalized")
            val matchingSigKeys =
                keyValueStore.allKeys().filter { key ->
                    key.startsWith(PREFIX_SIG_KEY) && key.removePrefix(PREFIX_SIG_KEY).contains(normalized)
                }
            for (sigKey in matchingSigKeys) {
                keyValueStore.remove(sigKey)
            }
            deletePushWakeKeyLocked(normalized)
        }

    /**
     * Records the bare account DID for [accountDid]'s SHA-256 hash so background
     * FCM push wakes can identify own-sibling sender leaves without foreground state.
     */
    fun storeAccountDid(accountDid: String) =
        synchronized(lock) {
            val canonicalDid = MlsSdkManager.stripDidFragment(accountDid)
            if (canonicalDid.isBlank()) return@synchronized
            val hash = MlsSdkManager.accountDidHashHex(canonicalDid)
            keyValueStore.putString(
                "$PREFIX_ACCOUNT_DID$hash",
                wrapBytes(canonicalDid.toByteArray(Charsets.UTF_8), "accountdid:$hash".toByteArray(Charsets.UTF_8)),
            )
        }

    /**
     * Resolves [accountDidHash] back to its wrapped bare account DID, or null if
     * unknown or unreadable.
     */
    fun loadAccountDidForHash(accountDidHash: String): String? =
        synchronized(lock) {
            val normalized = normalizeHash(accountDidHash)
            if (normalized.isEmpty()) return@synchronized null
            unwrapStringOrNull("$PREFIX_ACCOUNT_DID$normalized", "accountdid:$normalized")
        }

    /**
     * Retains recovery material returned by a destructive rotation until the account owner
     * explicitly acknowledges saving it. The payload is account-scoped and AES-GCM wrapped.
     */
    fun storePendingRecoveryMaterial(
        accountDid: String,
        generation: ULong,
        replacementRecoveryCode: String?,
        rekeyedPasskeyCount: Int,
    ) = synchronized(lock) {
        require(rekeyedPasskeyCount >= 0) { "Re-keyed passkey count must not be negative" }
        val hash = accountDidHash(accountDid)
        val code = replacementRecoveryCode?.trim()?.takeIf { it.isNotEmpty() }
        require(generation > 0uL) { "A recovery receipt must have a native generation" }
        val payload = "2\n$generation\n$rekeyedPasskeyCount\n${code.orEmpty()}".toByteArray(Charsets.UTF_8)
        keyValueStore.putString(
            "$PREFIX_RECOVERY_MATERIAL$hash",
            wrapBytes(payload, "recovery-material:$hash".toByteArray(Charsets.UTF_8)),
        )
    }

    fun loadPendingRecoveryMaterial(accountDid: String): PendingRecoveryMaterial? =
        synchronized(lock) {
            val hash = accountDidHash(accountDid)
            val payload =
                unwrapStringOrNull(
                    "$PREFIX_RECOVERY_MATERIAL$hash",
                    "recovery-material:$hash",
                ) ?: return@synchronized null
            val parts = payload.split('\n', limit = 4)
            if (parts.size != 4 || parts[0] != "2") return@synchronized null
            val generation = parts[1].toULongOrNull()?.takeIf { it > 0uL } ?: return@synchronized null
            val passkeyCount = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return@synchronized null
            PendingRecoveryMaterial(
                generation = generation,
                replacementRecoveryCode = parts[3].takeIf { it.isNotEmpty() },
                rekeyedPasskeyCount = passkeyCount,
            )
        }

    fun clearPendingRecoveryMaterial(accountDid: String) =
        synchronized(lock) {
            val hash = accountDidHash(accountDid)
            keyValueStore.remove("$PREFIX_RECOVERY_MATERIAL$hash")
        }

    private fun accountDidHash(accountDid: String): String {
        val canonicalDid = MlsSdkManager.stripDidFragment(accountDid)
        require(canonicalDid.isNotBlank()) { "Account DID must not be blank" }
        return MlsSdkManager.accountDidHashHex(canonicalDid)
    }

    /**
     * Stores the nest-issued `pushKey` for [accountDid] and the `kid -> DID`
     * index the FCM wake path uses to pick the key for a sealed wake
     * (version 2) without trial decryption. Replaces any earlier key and its
     * index entry for the same account.
     */
    fun storePushWakeKey(
        accountDid: String,
        pushKey: String,
    ) = synchronized(lock) {
        val did = accountDid.trim()
        val canonicalDid = MlsSdkManager.stripDidFragment(did)
        val hash = MlsSdkManager.accountDidHashHex(canonicalDid)
        val kid = SealedWakeEnvelope.deriveKid(pushKey)
        deletePushWakeKeyLocked(hash)
        if (canonicalDid.isNotBlank()) {
            keyValueStore.putString(
                "$PREFIX_ACCOUNT_DID$hash",
                wrapBytes(canonicalDid.toByteArray(Charsets.UTF_8), "accountdid:$hash".toByteArray(Charsets.UTF_8)),
            )
        }
        keyValueStore.putString(
            "$PREFIX_PUSH_WAKE_KEY$hash",
            wrapBytes(pushKey.toByteArray(Charsets.UTF_8), "pushwake:$hash".toByteArray(Charsets.UTF_8)),
        )
        keyValueStore.putString(
            "$PREFIX_PUSH_WAKE_KID$kid",
            wrapBytes(did.toByteArray(Charsets.UTF_8), "pushwakekid:$kid".toByteArray(Charsets.UTF_8)),
        )
    }

    /**
     * Resolves a sealed wake's `kid` to the account it is for and that
     * account's `pushKey`. Returns null for an unknown `kid`, an unreadable
     * entry, or an index entry whose stored key no longer derives that `kid`.
     */
    fun loadPushWakeKeyForKid(kid: String): PushWakeKey? =
        synchronized(lock) {
            if (kid.isEmpty() || !kid.all { it in '0'..'9' || it in 'a'..'f' }) return@synchronized null
            val did = unwrapStringOrNull("$PREFIX_PUSH_WAKE_KID$kid", "pushwakekid:$kid") ?: return@synchronized null
            val hash = MlsSdkManager.accountDidHashHex(MlsSdkManager.stripDidFragment(did))
            val pushKey = unwrapStringOrNull("$PREFIX_PUSH_WAKE_KEY$hash", "pushwake:$hash") ?: return@synchronized null
            if (SealedWakeEnvelope.deriveKid(pushKey) != kid) return@synchronized null
            PushWakeKey(accountDid = did, pushKey = pushKey)
        }

    /**
     * Returns true when a sealed-wake `pushKey` is stored for [accountDidHash].
     * Used to reject unsealed version 1 FCM wakes targeting accounts enrolled in
     * version 2 sealed wakes.
     */
    fun hasPushWakeKey(accountDidHash: String): Boolean =
        synchronized(lock) {
            val normalized = normalizeHash(accountDidHash)
            if (normalized.length != 64 || !normalized.all { it in '0'..'9' || it in 'a'..'f' }) {
                return@synchronized false
            }
            keyValueStore.getString("$PREFIX_PUSH_WAKE_KEY$normalized") != null
        }

    /** Removes the stored `pushKey` and its `kid` index entry for one account. */
    fun deletePushWakeKey(accountDidHash: String) =
        synchronized(lock) {
            deletePushWakeKeyLocked(normalizeHash(accountDidHash))
        }

    private fun deletePushWakeKeyLocked(normalizedHash: String) {
        keyValueStore.remove("$PREFIX_PUSH_WAKE_KEY$normalizedHash")
        // Scan the index instead of deriving the kid from the stored key, so a
        // key entry that can no longer be unwrapped still loses its index entry.
        val indexKeys = keyValueStore.allKeys().filter { it.startsWith(PREFIX_PUSH_WAKE_KID) }
        for (indexKey in indexKeys) {
            val kid = indexKey.removePrefix(PREFIX_PUSH_WAKE_KID)
            val did = unwrapStringOrNull(indexKey, "pushwakekid:$kid")
            if (did == null || MlsSdkManager.accountDidHashHex(MlsSdkManager.stripDidFragment(did)) == normalizedHash) {
                keyValueStore.remove(indexKey)
            }
        }
    }

    private fun unwrapStringOrNull(
        prefKey: String,
        aad: String,
    ): String? {
        val encoded = keyValueStore.getString(prefKey) ?: return null
        return runCatching {
            unwrapBytes(encoded, aad.toByteArray(Charsets.UTF_8)).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    /** The account a sealed wake is addressed to, and the key that opens it. */
    class PushWakeKey(
        val accountDid: String,
        val pushKey: String,
    )

    /**
     * `I10`: Returns the cached short-lived `chat-dpop` JWT iff unexpired;
     * never attempts an OAuth refresh inside the push or keystore layer.
     */
    override fun loadCachedChatDpopToken(accountDidHash: String): String? =
        synchronized(lock) {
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

    /** Atomically reserve the single-use getEntries token before dispatching its request. */
    internal fun consumePushReadToken(
        accountDidHash: String,
        expected: String,
    ): Boolean =
        synchronized(lock) {
            if (loadCachedChatDpopToken(accountDidHash) != expected) return@synchronized false
            val normalized = normalizeHash(accountDidHash)
            keyValueStore.remove("$PREFIX_DPOP_TOKEN$normalized")
            keyValueStore.remove("$PREFIX_DPOP_EXPIRES$normalized")
            true
        }

    override fun storeCachedChatDpopToken(
        accountDidHash: String,
        token: String,
        expiresAtMs: Long,
    ) = synchronized(lock) {
        val normalized = normalizeHash(accountDidHash)
        val wrapped =
            wrapBytes(
                token.toByteArray(Charsets.UTF_8),
                "dpop:$normalized".toByteArray(Charsets.UTF_8),
            )
        keyValueStore.putString("$PREFIX_DPOP_TOKEN$normalized", wrapped)
        keyValueStore.putString("$PREFIX_DPOP_EXPIRES$normalized", expiresAtMs.toString())
    }

    private fun wrapBytes(
        plaintext: ByteArray,
        aad: ByteArray,
    ): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKeyProvider())
        val iv = cipher.iv ?: throw MlsException.StorageFailed("Cipher did not generate GCM IV")
        if (iv.isEmpty() || iv.size > 64) {
            throw MlsException.StorageFailed("Unexpected GCM IV length: ${iv.size}")
        }
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val combined =
            ByteBuffer
                .allocate(1 + iv.size + ciphertext.size)
                .put(iv.size.toByte())
                .put(iv)
                .put(ciphertext)
                .array()
        return Base64.getEncoder().encodeToString(combined)
    }

    private fun unwrapBytes(
        encoded: String,
        aad: ByteArray,
    ): ByteArray {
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

        fun putString(
            key: String,
            value: String,
        )

        fun remove(key: String)

        fun allKeys(): Set<String>
    }

    // SharedPreferences.edit(commit = true) KTX discards commit()'s Boolean result,
    // which this fail-closed store must inspect to throw MlsException.StorageFailed on failure.
    @SuppressLint("UseKtx")
    private class SharedPrefsStore(
        private val prefs: SharedPreferences,
    ) : KeyValueStore {
        override fun getString(key: String): String? = prefs.getString(key, null)

        override fun putString(
            key: String,
            value: String,
        ) {
            if (!prefs.edit().putString(key, value).commit()) {
                throw MlsException.StorageFailed("Failed to persist wrapped MLS key material")
            }
        }

        override fun remove(key: String) {
            if (!prefs.edit().remove(key).commit()) {
                throw MlsException.StorageFailed("Failed to remove wrapped MLS key material")
            }
        }

        override fun allKeys(): Set<String> = prefs.all.keys.toSet()
    }

    private class InMemoryStore : KeyValueStore {
        private val map = LinkedHashMap<String, String>()

        override fun getString(key: String): String? = map[key]

        override fun putString(
            key: String,
            value: String,
        ) {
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
        private const val PREFIX_ACCOUNT_DID = "account_did:"
        private const val PREFIX_PUSH_WAKE_KEY = "push_wake_key:"
        private const val PREFIX_PUSH_WAKE_KID = "push_wake_kid:"
        private const val PREFIX_RECOVERY_MATERIAL = "recovery_material:"

        fun inMemoryForTesting(
            wrappingKey: SecretKey,
            clockMs: () -> Long = System::currentTimeMillis,
        ): AndroidKeyStoreBridge =
            AndroidKeyStoreBridge(
                keyValueStore = InMemoryStore(),
                wrappingKeyProvider = { wrappingKey },
                clockMs = clockMs,
            )

        private fun getOrCreateAndroidKeyStoreKey(): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
            (ks.getKey(WRAPPING_KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val keyGenerator =
                KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE_PROVIDER,
                )
            val spec =
                KeyGenParameterSpec
                    .Builder(
                        WRAPPING_KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }
}
