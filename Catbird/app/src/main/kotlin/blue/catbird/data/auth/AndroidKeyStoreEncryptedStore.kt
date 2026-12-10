package blue.catbird.data.auth

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import timber.log.Timber
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Exception raised when direct Android Keystore encrypted storage cannot
 * initialize, decrypt, verify AAD, or durably persist an entry. Callers must
 * fail closed and never fall back to plaintext storage.
 */
class EncryptedStoreException(
    message: String,
    cause: Throwable? = null,
) : GeneralSecurityException(message, cause)

/**
 * Direct Android Keystore AES-256-GCM key-value store modeled on
 * [blue.catbird.mls.AndroidKeyStoreBridge].
 *
 * Each entry is stored in private [SharedPreferences] under an opaque SHA-256
 * key digest (`e:<sha256(key)>`) with its plaintext payload
 * (`[4-byte keyLen][keyUtf8][valueUtf8]`) encrypted using a non-exportable
 * 256-bit `AES/GCM/NoPadding` key, randomized IVs, and per-entry AAD bound to
 * `<storeName>:<keyHash>`. Neither keys nor values are ever written in
 * plaintext, and Keystore failures always fail closed.
 *
 * Supports one-shot Phase 1 migration from legacy `EncryptedSharedPreferences`
 * files via [legacyMigrator].
 */
internal class AndroidKeyStoreEncryptedStore internal constructor(
    private val storeName: String,
    private val backing: KeyValueBacking,
    private val wrappingKeyProvider: () -> SecretKey,
    private val legacyMigrator: LegacyMigrationSpec? = null,
) {
    internal data class LegacyMigrationSpec(
        val legacyFileName: String,
        val legacyExists: () -> Boolean,
        val readLegacyEntries: () -> Map<String, String>,
        val deleteLegacyFile: () -> Unit,
    )

    internal interface KeyValueBacking {
        fun getString(key: String): String?

        fun putString(
            key: String,
            value: String,
        ): Boolean

        fun putAll(entries: Map<String, String>): Boolean

        fun remove(key: String): Boolean

        fun removeAll(keys: Collection<String>): Boolean

        fun applyChanges(
            puts: Map<String, String>,
            removes: Collection<String>,
        ): Boolean

        fun allKeys(): Set<String>
    }

    // SharedPreferences.edit(commit = true) KTX discards commit()'s Boolean result,
    // which this fail-closed encrypted store must inspect to verify persistence.
    @SuppressLint("UseKtx")
    private class SharedPrefsBacking(
        private val prefs: SharedPreferences,
    ) : KeyValueBacking {
        override fun getString(key: String): String? = prefs.getString(key, null)

        override fun putString(
            key: String,
            value: String,
        ): Boolean = prefs.edit().putString(key, value).commit()

        override fun putAll(entries: Map<String, String>): Boolean {
            val editor = prefs.edit()
            for ((k, v) in entries) {
                editor.putString(k, v)
            }
            return editor.commit()
        }

        override fun remove(key: String): Boolean = prefs.edit().remove(key).commit()

        override fun removeAll(keys: Collection<String>): Boolean {
            val editor = prefs.edit()
            for (k in keys) {
                editor.remove(k)
            }
            return editor.commit()
        }

        override fun applyChanges(
            puts: Map<String, String>,
            removes: Collection<String>,
        ): Boolean {
            val editor = prefs.edit()
            for (k in removes) {
                editor.remove(k)
            }
            for ((k, v) in puts) {
                editor.putString(k, v)
            }
            return editor.commit()
        }

        override fun allKeys(): Set<String> = prefs.all.keys.toSet()
    }

    internal class InMemoryBacking : KeyValueBacking {
        private val map = LinkedHashMap<String, String>()

        override fun getString(key: String): String? = map[key]

        override fun putString(
            key: String,
            value: String,
        ): Boolean {
            map[key] = value
            return true
        }

        override fun putAll(entries: Map<String, String>): Boolean {
            map.putAll(entries)
            return true
        }

        override fun remove(key: String): Boolean {
            map.remove(key)
            return true
        }

        override fun removeAll(keys: Collection<String>): Boolean {
            keys.forEach { map.remove(it) }
            return true
        }

        override fun applyChanges(
            puts: Map<String, String>,
            removes: Collection<String>,
        ): Boolean {
            removes.forEach { map.remove(it) }
            map.putAll(puts)
            return true
        }

        override fun allKeys(): Set<String> = map.keys.toSet()

        fun rawEntriesSnapshot(): Map<String, String> = LinkedHashMap(map)
    }

    private val lock = Any()

    @Volatile
    private var migrationChecked = false

    /**
     * Resolved wrapping-key handle. Loading it costs an `AndroidKeyStore` Binder round
     * trip, so it is resolved once and reused until a key error drops it (see [withKeyLocked]).
     * Only the opaque key handle is cached; entry values are never cached here.
     */
    @Volatile
    private var cachedKey: SecretKey? = null

    private fun ensureReadyLocked(): SecretKey {
        // Always acquire the Android Keystore key first so unavailability fails closed
        // before reading or touching any legacy file.
        val wrappingKey =
            cachedKey ?: try {
                wrappingKeyProvider()
            } catch (e: EncryptedStoreException) {
                throw e
            } catch (e: Throwable) {
                throw EncryptedStoreException("Android Keystore unavailable for store $storeName", e)
            }

        if (!migrationChecked) {
            runOneShotMigrationLocked(wrappingKey)
            migrationChecked = true
        }
        cachedKey = wrappingKey
        return wrappingKey
    }

    /**
     * Runs [op] with the cached wrapping key. If it fails with a key error (the key was
     * invalidated, deleted, or the Keystore handle went stale), drops the cached handle,
     * reloads the key once, and retries. A second failure drops the handle again and
     * surfaces as [EncryptedStoreException]. Errors that are not key errors (tamper,
     * corruption, persistence) propagate unchanged with no retry.
     */
    private inline fun <T> withKeyLocked(op: (SecretKey) -> T): T {
        val key = ensureReadyLocked()
        try {
            return op(key)
        } catch (e: Throwable) {
            if (!isKeyError(e)) throw e
            Timber.w(e, "Wrapping key error in store %s; reloading key once", storeName)
            cachedKey = null
        }
        val fresh = ensureReadyLocked()
        try {
            return op(fresh)
        } catch (e: Throwable) {
            cachedKey = null
            if (e is EncryptedStoreException) throw e
            throw EncryptedStoreException("Wrapping key unusable for store $storeName after reload", e)
        }
    }

    private fun runOneShotMigrationLocked(wrappingKey: SecretKey) {
        val spec = legacyMigrator ?: return
        if (backing.getString(MIGRATION_DONE_KEY) == MIGRATION_DONE_VALUE) {
            if (spec.legacyExists()) {
                runCatching { spec.deleteLegacyFile() }
                    .onFailure { Timber.w(it, "Failed to clean up leftover legacy prefs %s", spec.legacyFileName) }
            }
            return
        }
        if (!spec.legacyExists()) {
            if (!backing.putString(MIGRATION_DONE_KEY, MIGRATION_DONE_VALUE)) {
                throw EncryptedStoreException("Failed to record migration marker for $storeName")
            }
            return
        }

        val legacyEntries =
            try {
                spec.readLegacyEntries()
            } catch (e: Exception) {
                if (LegacyEncryptedPrefsMigrator.isCorruptedLegacyPrefsError(e)) {
                    Timber.w(
                        e,
                        "Legacy EncryptedSharedPreferences %s is unreadable; wiping legacy file and starting clean",
                        spec.legacyFileName,
                    )
                    runCatching { spec.deleteLegacyFile() }
                    if (!backing.putString(MIGRATION_DONE_KEY, MIGRATION_DONE_VALUE)) {
                        throw EncryptedStoreException("Failed to commit migration marker after legacy cleanup for $storeName")
                    }
                    return
                }
                throw EncryptedStoreException("Failed to read legacy store ${spec.legacyFileName}", e)
            }

        val batch = LinkedHashMap<String, String>(legacyEntries.size + 1)
        for ((logicalKey, value) in legacyEntries) {
            val keyHash = hashKey(logicalKey)
            batch["$ENTRY_PREFIX$keyHash"] = encryptEntry(wrappingKey, logicalKey, value, keyHash)
        }
        batch[MIGRATION_DONE_KEY] = MIGRATION_DONE_VALUE

        if (!backing.putAll(batch)) {
            throw EncryptedStoreException("Failed to commit migrated entries for $storeName")
        }
        runCatching { spec.deleteLegacyFile() }
            .onFailure { Timber.w(it, "Failed to delete migrated legacy prefs %s", spec.legacyFileName) }
    }

    fun getString(key: String): String? =
        synchronized(lock) {
            // Resolve the key (and run any pending legacy migration) before reading the entry.
            ensureReadyLocked()
            val keyHash = hashKey(key)
            val encoded = backing.getString("$ENTRY_PREFIX$keyHash") ?: return@synchronized null
            val (decodedKey, decodedValue) = withKeyLocked { decryptEntry(it, encoded, keyHash) }
            if (decodedKey != key) {
                throw EncryptedStoreException("Decrypted key mismatch in store $storeName")
            }
            decodedValue
        }

    fun putString(
        key: String,
        value: String,
    ) = synchronized(lock) {
        val keyHash = hashKey(key)
        val wrapped = withKeyLocked { encryptEntry(it, key, value, keyHash) }
        if (!backing.putString("$ENTRY_PREFIX$keyHash", wrapped)) {
            throw EncryptedStoreException("Failed to persist encrypted entry in store $storeName")
        }
    }

    fun putStrings(entries: Map<String, String?>) =
        synchronized(lock) {
            val toPut = LinkedHashMap<String, String>()
            val toRemove = ArrayList<String>()
            withKeyLocked { wrappingKey ->
                toPut.clear()
                toRemove.clear()
                for ((logicalKey, value) in entries) {
                    val keyHash = hashKey(logicalKey)
                    val storageKey = "$ENTRY_PREFIX$keyHash"
                    if (value == null) {
                        toRemove.add(storageKey)
                    } else {
                        toPut[storageKey] = encryptEntry(wrappingKey, logicalKey, value, keyHash)
                    }
                }
            }
            if ((toPut.isNotEmpty() || toRemove.isNotEmpty()) && !backing.applyChanges(toPut, toRemove)) {
                throw EncryptedStoreException("Failed to persist encrypted batch in store $storeName")
            }
        }

    fun remove(key: String) =
        synchronized(lock) {
            ensureReadyLocked()
            val storageKey = "$ENTRY_PREFIX${hashKey(key)}"
            if (!backing.remove(storageKey)) {
                throw EncryptedStoreException("Failed to remove encrypted entry in store $storeName")
            }
        }

    fun removeAllExcept(preservedLogicalKeys: Set<String>) =
        synchronized(lock) {
            ensureReadyLocked()
            val keepStorageKeys = preservedLogicalKeys.map { "$ENTRY_PREFIX${hashKey(it)}" }.toSet()
            val toDelete =
                backing.allKeys().filter { storageKey ->
                    storageKey.startsWith(ENTRY_PREFIX) && storageKey !in keepStorageKeys
                }
            if (toDelete.isNotEmpty() && !backing.removeAll(toDelete)) {
                throw EncryptedStoreException("Failed to clear entries in store $storeName")
            }
        }

    fun allKeys(): Set<String> =
        synchronized(lock) {
            withKeyLocked { wrappingKey ->
                val keys = LinkedHashSet<String>()
                for (storageKey in backing.allKeys()) {
                    if (!storageKey.startsWith(ENTRY_PREFIX)) continue
                    val keyHash = storageKey.removePrefix(ENTRY_PREFIX)
                    val encoded = backing.getString(storageKey) ?: continue
                    val (decodedKey, _) = decryptEntry(wrappingKey, encoded, keyHash)
                    keys.add(decodedKey)
                }
                keys
            }
        }

    private fun encryptEntry(
        wrappingKey: SecretKey,
        logicalKey: String,
        value: String,
        keyHash: String,
    ): String {
        val keyBytes = logicalKey.toByteArray(Charsets.UTF_8)
        val valBytes = value.toByteArray(Charsets.UTF_8)
        val plaintext =
            ByteBuffer
                .allocate(4 + keyBytes.size + valBytes.size)
                .putInt(keyBytes.size)
                .put(keyBytes)
                .put(valBytes)
                .array()
        try {
            val aad = "$storeName:$keyHash".toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            val iv =
                cipher.iv
                    ?: throw EncryptedStoreException("Cipher did not generate randomized GCM IV for $storeName")
            if (iv.isEmpty() || iv.size > MAX_IV_LEN) {
                throw EncryptedStoreException("Unexpected GCM IV length: ${iv.size}")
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
        } finally {
            plaintext.fill(0)
            valBytes.fill(0)
        }
    }

    private fun decryptEntry(
        wrappingKey: SecretKey,
        encoded: String,
        keyHash: String,
    ): Pair<String, String> {
        val combined =
            try {
                Base64.getDecoder().decode(encoded)
            } catch (e: IllegalArgumentException) {
                throw EncryptedStoreException("Corrupt base64 entry in store $storeName", e)
            }
        if (combined.size <= 1) {
            throw EncryptedStoreException("Truncated encrypted entry in store $storeName")
        }
        val ivLen = combined[0].toInt() and 0xFF
        if (ivLen <= 0 || ivLen > MAX_IV_LEN || combined.size <= 1 + ivLen) {
            throw EncryptedStoreException("Invalid GCM IV length in store $storeName")
        }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val aad = "$storeName:$keyHash".toByteArray(Charsets.UTF_8)
        val plaintext =
            try {
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.updateAAD(aad)
                cipher.doFinal(ciphertext)
            } catch (e: Throwable) {
                throw EncryptedStoreException("AES-GCM authentication failed in store $storeName", e)
            }
        try {
            if (plaintext.size < 4) {
                throw EncryptedStoreException("Corrupt decrypted payload header in store $storeName")
            }
            val keyLen = ByteBuffer.wrap(plaintext, 0, 4).int
            if (keyLen < 0 || 4 + keyLen > plaintext.size) {
                throw EncryptedStoreException("Corrupt decrypted key length in store $storeName")
            }
            val decodedKey = String(plaintext, 4, keyLen, Charsets.UTF_8)
            val decodedValue = String(plaintext, 4 + keyLen, plaintext.size - 4 - keyLen, Charsets.UTF_8)
            return decodedKey to decodedValue
        } finally {
            plaintext.fill(0)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val MAX_IV_LEN = 64
        internal const val ENTRY_PREFIX = "e:"
        internal const val MIGRATION_DONE_KEY = "__migration_v1_complete"
        internal const val MIGRATION_DONE_VALUE = "true"

        fun create(
            context: Context,
            storeName: String,
            keyAlias: String,
            legacyEncryptedPrefsName: String? = null,
        ): AndroidKeyStoreEncryptedStore {
            val appContext = context.applicationContext
            val backing =
                SharedPrefsBacking(
                    appContext.getSharedPreferences(storeName, Context.MODE_PRIVATE),
                )
            val migrator =
                legacyEncryptedPrefsName?.let { legacyName ->
                    LegacyMigrationSpec(
                        legacyFileName = legacyName,
                        legacyExists = { LegacyEncryptedPrefsMigrator.legacyPrefsFileExists(appContext, legacyName) },
                        readLegacyEntries = { LegacyEncryptedPrefsMigrator.readAllStringEntries(appContext, legacyName) },
                        deleteLegacyFile = { appContext.deleteSharedPreferences(legacyName) },
                    )
                }
            return AndroidKeyStoreEncryptedStore(
                storeName = storeName,
                backing = backing,
                wrappingKeyProvider = { getOrCreateAndroidKeyStoreKey(keyAlias) },
                legacyMigrator = migrator,
            )
        }

        internal fun inMemoryForTesting(
            storeName: String,
            wrappingKey: SecretKey,
            backing: KeyValueBacking = InMemoryBacking(),
            legacyMigrator: LegacyMigrationSpec? = null,
        ): AndroidKeyStoreEncryptedStore =
            AndroidKeyStoreEncryptedStore(
                storeName = storeName,
                backing = backing,
                wrappingKeyProvider = { wrappingKey },
                legacyMigrator = legacyMigrator,
            )

        /**
         * True when [error] (or a cause) means the wrapping key itself is unusable:
         * invalidated (`KeyPermanentlyInvalidatedException` is an [InvalidKeyException]),
         * deleted, or a stale Keystore handle. AEAD tag failures are not key errors: they
         * mean tamper or corruption, and reloading the key would not change the outcome.
         */
        internal fun isKeyError(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 8) {
                when (current) {
                    is InvalidKeyException,
                    is UnrecoverableKeyException,
                    is KeyStoreException,
                    is ProviderException,
                    -> return true
                }
                current = current.cause
                depth++
            }
            return false
        }

        internal fun hashKey(logicalKey: String): String {
            val digest =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(logicalKey.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun getOrCreateAndroidKeyStoreKey(alias: String): SecretKey {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
            (ks.getKey(alias, null) as? SecretKey)?.let { return it }
            val keyGenerator =
                KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE_PROVIDER,
                )
            val spec =
                KeyGenParameterSpec
                    .Builder(
                        alias,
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
