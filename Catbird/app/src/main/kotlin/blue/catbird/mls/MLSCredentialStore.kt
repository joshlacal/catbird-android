package blue.catbird.mls

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypted persistent storage for MLS credentials (signing keys, MLS DIDs,
 * device UUIDs) in the OpenMLS 0.9 clean storage generation.
 * Backs [OrchestratorCredentialCallback] via [MLSPlatformLayer].
 *
 * All values are scoped per user-DID in account-scoped containers so that
 * switching accounts doesn't leak credentials between identities.
 */
@Singleton
class MLSCredentialStore @Inject constructor(
    private val appContext: Application,
) : DeviceAuthBindingStatusStore {
    private var customContextProvider: (() -> Context?)? = null
    private var customPrefsProvider: ((userDid: String) -> SharedPreferences)? = null
    private var customAliasChecker: ((alias: String) -> Boolean)? = null
    private var customFileExistsChecker: ((fileName: String) -> Boolean)? = null

    internal constructor(
        prefsProvider: (userDid: String) -> SharedPreferences,
        aliasChecker: ((alias: String) -> Boolean)? = null,
        fileExistsChecker: ((fileName: String) -> Boolean)? = null,
        contextProvider: (() -> Context?)? = null,
    ) : this(appContext = Application()) {
        this.customPrefsProvider = prefsProvider
        this.customAliasChecker = aliasChecker
        this.customFileExistsChecker = fileExistsChecker
        this.customContextProvider = contextProvider ?: { null }
    }

    internal constructor(testPreferences: () -> SharedPreferences) :
        this(prefsProvider = { _ -> testPreferences() })

    companion object {
        private const val KEY_SIGNING = "signing_key"
        private const val KEY_SIGNING_PUBLIC = "signing_public_key"
        private const val KEY_MLS_DID = "mls_did"
        private const val KEY_DEVICE_UUID = "device_uuid"
        private const val KEY_SERVER_DEVICE_ID = "server_device_id"
        private const val KEY_DEVICE_AUTH_ID = "device_auth_id"
        private const val KEY_DEVICE_AUTH_VERSION = "device_auth_version"
        private const val KEY_DEVICE_AUTH_BOUND_AT = "device_auth_bound_at"
        private const val KEY_DEVICE_AUTH_GENERATION = "device_auth_generation"
        private const val KEY_SERVER_AUTH_GENERATION = "server_auth_generation"
        private const val KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID = "device_record_published_device_id"
        private const val KEY_DEVICE_RECORD_PUBLISHED_KEY = "device_record_published_key"
        private const val KEY_DEVICE_AUTH_JKT = "device_auth_jkt"
        private const val KEY_EVENT_STREAM_CURSOR = "event_stream_cursor"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"

        private fun encryptedPreferences(appContext: Context, userDid: String): SharedPreferences {
            val masterKey = MasterKey.Builder(appContext, MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val fileName = MLSStorageGeneration.credentialsPrefsName(userDid)
            return EncryptedSharedPreferences.create(
                appContext,
                fileName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }

    enum class ContainerState {
        ABSENT,
        COMPLETE,
        PARTIAL,
    }

    fun containerLock(userDid: String): Any =
        MLSStorageCoordinator.resourceLock(MLSStorageGeneration.KIND_CREDENTIALS, MLSStorageGeneration.normalizeDid(userDid))

    private fun hasKeystoreAlias(alias: String): Boolean {
        return try {
            val keyStore = java.security.KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            keyStore.containsAlias(alias)
        } catch (e: Throwable) {
            if (e is MLSStorageInitializationException) throw e
            throw MLSStorageInitializationException.UnreadableState(
                "Failed to query KeyStore for alias $alias",
                e,
            )
        }
    }

    private fun sharedPrefsFileExists(fileName: String): Boolean {
        val ctx = context() ?: return false
        val dataDir = ctx.applicationInfo?.dataDir?.let { java.io.File(it) } ?: ctx.filesDir?.parentFile
        val prefsFile = if (dataDir != null) java.io.File(java.io.File(dataDir, "shared_prefs"), "$fileName.xml") else null
        return prefsFile?.exists() == true
    }

    private fun context(): Context? =
        if (customPrefsProvider != null) customContextProvider?.invoke() else appContext

    private fun aliasExists(alias: String): Boolean =
        customAliasChecker?.invoke(alias)
            ?: (if (customPrefsProvider == null) hasKeystoreAlias(alias) else true)

    private fun fileExists(fileName: String): Boolean =
        customFileExistsChecker?.invoke(fileName)
            ?: (if (customPrefsProvider == null) sharedPrefsFileExists(fileName) else true)

    fun classifyContainer(userDid: String): ContainerState {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        val fileName = MLSStorageGeneration.credentialsPrefsName(normalized)
        val hasUserXml = fileExists(fileName)
        val hasSharedAlias = aliasExists(MLSStorageGeneration.CREDENTIALS_MASTER_KEY_ALIAS)

        return when {
            hasSharedAlias && hasUserXml -> ContainerState.COMPLETE
            !hasUserXml -> ContainerState.ABSENT
            else -> ContainerState.PARTIAL
        }
    }

    fun hasCredentialContainer(userDid: String, sessionRevision: Long? = null): Boolean {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        if (sessionRevision != null && sessionRevision != MLSStorageCoordinator.currentRevision(normalized)) {
            return false
        }
        val permitted = sessionRevision != null && MLSStorageCoordinator.isPermitted(normalized, sessionRevision)
        if (MLSStorageCoordinator.isTombstoned(normalized) && !permitted) return false
        return when (classifyContainer(userDid)) {
            ContainerState.COMPLETE -> true
            ContainerState.ABSENT -> false
            ContainerState.PARTIAL -> {
                val fileName = MLSStorageGeneration.credentialsPrefsName(normalized)
                throw MLSStorageInitializationException.MixedState(
                    "Partial credentials secure store state for ${userDid.take(16)}: XML exists but MasterKey alias is missing (file=$fileName)"
                )
            }
        }
    }
    private fun checkWriteAllowed(userDid: String, sessionRevision: Long? = null) {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        if (sessionRevision != null && sessionRevision != MLSStorageCoordinator.currentRevision(normalized)) {
            throw MLSStorageInitializationException.UnreadableState(
                "Stale credentials write for ${normalized.take(16)}: revision $sessionRevision is obsolete"
            )
        }
        val permitted = sessionRevision != null && MLSStorageCoordinator.isPermitted(normalized, sessionRevision)
        if (MLSStorageCoordinator.isTombstoned(normalized) && !permitted) {
            throw MLSStorageInitializationException.UnreadableState(
                "Account ${normalized.take(16)} is tombstoned/reset; cannot write credentials"
            )
        }
        if (classifyContainer(userDid) == ContainerState.PARTIAL) {
            val fileName = MLSStorageGeneration.credentialsPrefsName(normalized)
            throw MLSStorageInitializationException.MixedState(
                "Cannot write to partial credentials secure store state for ${userDid.take(16)}: XML exists but MasterKey alias is missing (file=$fileName)"
            )
        }
    }

    private fun prefs(userDid: String): SharedPreferences {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        return customPrefsProvider?.invoke(normalized)
            ?: encryptedPreferences(appContext, normalized)
    }

    fun storeSigningKey(userDid: String, keyData: ByteArray, sessionRevision: Long? = null) {
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val p = prefs(userDid)
            val committed = p.edit().putString(userKey(userDid, KEY_SIGNING), keyData.toHex()).commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit signing key for ${userDid.take(16)}"
                )
            }
            Timber.d("MLS signing key stored for ${userDid.take(16)}...")
        }
    }

    fun getSigningKey(userDid: String, sessionRevision: Long? = null): ByteArray? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return null
            return prefs(userDid).getString(userKey(userDid, KEY_SIGNING), null)?.hexToBytes()
        }
    }
    /** The immutable Ed25519 public key paired with the Rust-owned signer. */
    fun storeSigningPublicKey(userDid: String, publicKey: ByteArray, sessionRevision: Long? = null) {
        require(publicKey.size == 32) { "Ed25519 public key must be 32 bytes" }
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val committed = prefs(userDid).edit().putString(userKey(userDid, KEY_SIGNING_PUBLIC), publicKey.toHex()).commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit signing public key for ${userDid.take(16)}"
                )
            }
        }
    }

    fun getSigningPublicKey(userDid: String, sessionRevision: Long? = null): ByteArray? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return null
            return prefs(userDid).getString(userKey(userDid, KEY_SIGNING_PUBLIC), null)?.hexToBytes()
        }
    }

    fun deleteSigningKey(userDid: String, sessionRevision: Long? = null) {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return
            val committed = prefs(userDid).edit()
                .remove(userKey(userDid, KEY_SIGNING))
                .remove(userKey(userDid, KEY_SIGNING_PUBLIC))
                .commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit signing key deletion for ${userDid.take(16)}"
                )
            }
        }
    }

    fun storeMlsDid(userDid: String, mlsDid: String, sessionRevision: Long? = null) {
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val committed = prefs(userDid).edit().putString(userKey(userDid, KEY_MLS_DID), mlsDid).commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit MLS DID for ${userDid.take(16)}"
                )
            }
            Timber.d("MLS DID stored for ${userDid.take(16)}... -> ${mlsDid.take(32)}")
        }
    }

    fun getMlsDid(userDid: String, sessionRevision: Long? = null): String? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return null
            return prefs(userDid).getString(userKey(userDid, KEY_MLS_DID), null)
        }
    }

    fun storeDeviceUuid(userDid: String, uuid: String, sessionRevision: Long? = null) {
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val committed = prefs(userDid).edit().putString(userKey(userDid, KEY_DEVICE_UUID), uuid).commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit device UUID for ${userDid.take(16)}"
                )
            }
        }
    }

    fun getDeviceUuid(userDid: String, sessionRevision: Long? = null): String? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return null
            return prefs(userDid).getString(userKey(userDid, KEY_DEVICE_UUID), null)
        }
    }

    /** The server-issued device id is distinct from the locally minted UUID. */
    fun storeServerDeviceId(userDid: String, deviceId: String, sessionRevision: Long? = null) {
        require(deviceId.isNotBlank())
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val committed = prefs(userDid).edit().putString(userKey(userDid, KEY_SERVER_DEVICE_ID), deviceId).commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit server device ID for ${userDid.take(16)}"
                )
            }
        }
    }

    fun getServerDeviceId(userDid: String, sessionRevision: Long? = null): String? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return null
            return prefs(userDid).getString(userKey(userDid, KEY_SERVER_DEVICE_ID), null)
        }
    }

    /** Enrolled devices seed both identifiers. An existing local UUID still identifies the local tuple. */
    fun storeOrchestratorDeviceId(userDid: String, deviceId: String, sessionRevision: Long? = null) {
        require(deviceId.isNotBlank())
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val p = prefs(userDid)
            val localKey = userKey(userDid, KEY_DEVICE_UUID)
            val local = p.getString(localKey, null)
            val editor = p.edit().putString(userKey(userDid, KEY_SERVER_DEVICE_ID), deviceId)
            if (local.isNullOrBlank()) {
                editor.putString(localKey, deviceId)
            } else if (local != deviceId) {
                Timber.w("Retaining existing local MLS device UUID after enrollment")
            }
            editor.commitDeviceMetadata()
        }
    }

    fun storeServerAuthGeneration(userDid: String, authGeneration: Long, sessionRevision: Long? = null) {
        require(authGeneration > 0L) { "authGeneration must be positive" }
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            prefs(userDid).edit()
                .putLong(userKey(userDid, KEY_SERVER_AUTH_GENERATION), authGeneration)
                .commitDeviceMetadata()
        }
    }

    fun getServerAuthGeneration(userDid: String, sessionRevision: Long? = null): Long? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return null
            return prefs(userDid).getLong(userKey(userDid, KEY_SERVER_AUTH_GENERATION), 0L)
                .takeIf { it > 0L }
        }
    }

    fun storeDeviceRecordPublished(userDid: String, deviceId: String, publicKey: ByteArray, sessionRevision: Long? = null) {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(publicKey.size == 32) { "publicKey must be exactly 32 bytes" }
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            prefs(userDid).edit()
                .putString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID), deviceId)
                .putString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY), publicKey.toHex())
                .commitDeviceMetadata()
        }
    }

    fun isDeviceRecordPublished(userDid: String, deviceId: String, publicKey: ByteArray, sessionRevision: Long? = null): Boolean {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return false
            val p = prefs(userDid)
            return p.getString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID), null) == deviceId &&
                publicKey.toHex().equals(p.getString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY), null), ignoreCase = true)
        }
    }

    fun clearDeviceRecordPublished(userDid: String, sessionRevision: Long? = null) {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return
            prefs(userDid).edit()
                .remove(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID))
                .remove(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY))
                .commitDeviceMetadata()
        }
    }

    private fun SharedPreferences.Editor.commitDeviceMetadata() {
        if (!commit()) {
            throw MLSStorageInitializationException.UnreadableState("Failed to commit MLS device metadata")
        }
    }

    enum class CredentialTupleState {
        ABSENT,
        COMPLETE,
        PARTIAL,
        CORRUPT,
    }

    fun checkCredentialTupleState(userDid: String, sessionRevision: Long? = null): CredentialTupleState {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) {
                return CredentialTupleState.ABSENT
            }
            val p = prefs(userDid)
            val hasSigning = p.contains(userKey(userDid, KEY_SIGNING))
            val hasDid = p.contains(userKey(userDid, KEY_MLS_DID))
            val hasDeviceUuid = p.contains(userKey(userDid, KEY_DEVICE_UUID))

            val count = listOf(hasSigning, hasDid, hasDeviceUuid).count { it }
            return when (count) {
                0 -> CredentialTupleState.ABSENT
                3 -> CredentialTupleState.COMPLETE
                else -> CredentialTupleState.PARTIAL
            }
        }
    }

    fun hasCredentials(userDid: String, sessionRevision: Long? = null): Boolean {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) {
                return false
            }
            return when (val state = checkCredentialTupleState(userDid, sessionRevision)) {
                CredentialTupleState.ABSENT -> false
                CredentialTupleState.COMPLETE -> true
                CredentialTupleState.PARTIAL, CredentialTupleState.CORRUPT -> {
                    throw MLSStorageInitializationException.MixedState(
                        "Partial or corrupt credential tuple for ${userDid.take(16)} (state=$state)"
                    )
                }
            }
        }
    }

    fun storeCredentialTuple(
        userDid: String,
        signingKey: ByteArray,
        mlsDid: String,
        deviceUuid: String,
        signingPublicKey: ByteArray? = null,
        serverDeviceId: String? = null,
        sessionRevision: Long? = null,
    ) {
        require(signingKey.isNotEmpty())
        require(mlsDid.isNotBlank())
        require(deviceUuid.isNotBlank())
        if (signingPublicKey != null) {
            require(signingPublicKey.size == 32)
        }

        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val editor = prefs(userDid).edit()
                .putString(userKey(userDid, KEY_SIGNING), signingKey.toHex())
                .putString(userKey(userDid, KEY_MLS_DID), mlsDid)
                .putString(userKey(userDid, KEY_DEVICE_UUID), deviceUuid)

            if (signingPublicKey != null) {
                editor.putString(userKey(userDid, KEY_SIGNING_PUBLIC), signingPublicKey.toHex())
            }
            if (serverDeviceId != null) {
                editor.putString(userKey(userDid, KEY_SERVER_DEVICE_ID), serverDeviceId)
            }

            val committed = editor.commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit credential tuple for ${userDid.take(16)}"
                )
            }
        }
    }

    override fun begin(userDid: String, sessionRevision: Long?): Long {
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid, sessionRevision)
            val generation = nextDeviceAuthGeneration(userDid, sessionRevision)
            prefs(userDid).edit()
                .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), generation)
                .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_JKT))
                .apply()
            return generation
        }
    }

    override fun saveIfCurrent(
        userDid: String,
        generation: Long,
        status: DeviceAuthBindingStatus,
        sessionRevision: Long?,
    ): Boolean {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return false
            if (deviceAuthGeneration(userDid, sessionRevision) != generation) return false
            prefs(userDid).edit()
                .putString(userKey(userDid, KEY_DEVICE_AUTH_ID), status.deviceId)
                .putInt(userKey(userDid, KEY_DEVICE_AUTH_VERSION), status.bindingVersion)
                .putString(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT), status.boundAt)
                .apply {
                    if (status.dpopJkt.isNullOrBlank()) {
                        remove(userKey(userDid, KEY_DEVICE_AUTH_JKT))
                    } else {
                        putString(userKey(userDid, KEY_DEVICE_AUTH_JKT), status.dpopJkt)
                    }
                }
                .apply()
            return true
        }
    }

    fun getDeviceAuthBinding(userDid: String): DeviceAuthBindingStatus? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid)) return null
            val p = prefs(userDid)
            val deviceId = p.getString(userKey(userDid, KEY_DEVICE_AUTH_ID), null) ?: return null
            val versionKey = userKey(userDid, KEY_DEVICE_AUTH_VERSION)
            if (!p.contains(versionKey)) return null
            val boundAt = p.getString(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT), null) ?: return null
            val jkt = p.getString(userKey(userDid, KEY_DEVICE_AUTH_JKT), null)
            return DeviceAuthBindingStatus(deviceId, p.getInt(versionKey, 0), boundAt, jkt)
        }
    }

    /** Capture the gateway's DPoP thumbprint only while a server binding exists. */
    fun saveObservedDeviceAuthJkt(userDid: String, jkt: String) {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid)) return
            val p = prefs(userDid)
            if (jkt.isBlank() || !p.contains(userKey(userDid, KEY_DEVICE_AUTH_ID))) return
            p.edit().putString(userKey(userDid, KEY_DEVICE_AUTH_JKT), jkt).apply()
        }
    }

    fun deviceAuthGeneration(userDid: String, sessionRevision: Long? = null): Long {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid, sessionRevision)) return 0L
            return prefs(userDid).getLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), 0L)
        }
    }

    private fun invalidateDeviceAuthBinding(userDid: String) {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid)) return
            prefs(userDid).edit()
                .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), nextDeviceAuthGeneration(userDid))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
                .remove(userKey(userDid, KEY_DEVICE_AUTH_JKT))
                .apply()
        }
    }

    fun clearDeviceAuthBinding(userDid: String, deviceId: String) {
        require(deviceId.isNotBlank())
        invalidateDeviceAuthBinding(userDid)
    }

    fun getEventStreamCursor(userDid: String): String? {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid)) return null
            return prefs(userDid).getString(userKey(userDid, KEY_EVENT_STREAM_CURSOR), null)
        }
    }

    fun saveEventStreamCursor(userDid: String, cursor: String) {
        synchronized(containerLock(userDid)) {
            checkWriteAllowed(userDid)
            prefs(userDid).edit().putString(userKey(userDid, KEY_EVENT_STREAM_CURSOR), cursor).apply()
        }
    }

    fun clearEventStreamCursor(userDid: String) {
        synchronized(containerLock(userDid)) {
            if (!hasCredentialContainer(userDid)) return
            prefs(userDid).edit().remove(userKey(userDid, KEY_EVENT_STREAM_CURSOR)).apply()
        }
    }

    fun deleteCredentialContainer(userDid: String): Boolean {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        return synchronized(containerLock(normalized)) {
            val fileName = MLSStorageGeneration.credentialsPrefsName(normalized)
            val ctx = context()
            val deleted = ctx?.deleteSharedPreferences(fileName) ?: true
            if (hasCredentialContainer(normalized)) {
                val editor = prefs(normalized).edit()
                editor.remove(userKey(normalized, KEY_SIGNING))
                editor.remove(userKey(normalized, KEY_SIGNING_PUBLIC))
                editor.remove(userKey(normalized, KEY_MLS_DID))
                editor.remove(userKey(normalized, KEY_DEVICE_UUID))
                editor.remove(userKey(normalized, KEY_SERVER_DEVICE_ID))
                editor.remove(userKey(normalized, KEY_DEVICE_AUTH_ID))
                editor.remove(userKey(normalized, KEY_DEVICE_AUTH_VERSION))
                editor.remove(userKey(normalized, KEY_DEVICE_AUTH_BOUND_AT))
                editor.remove(userKey(normalized, KEY_SERVER_AUTH_GENERATION))
                editor.remove(userKey(normalized, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID))
                editor.remove(userKey(normalized, KEY_DEVICE_RECORD_PUBLISHED_KEY))
                editor.remove(userKey(normalized, KEY_DEVICE_AUTH_GENERATION))
                editor.remove(userKey(normalized, KEY_DEVICE_AUTH_JKT))
                editor.remove(userKey(normalized, KEY_EVENT_STREAM_CURSOR))
                editor.commit()
            }
            deleted
        }
    }

    fun resetCredentials(userDid: String) {
        deleteCredentialContainer(userDid)
        Timber.i("Reset all clean MLS credentials for ${userDid.take(16)}...")
    }

    fun clearAll(userDid: String, sessionRevision: Long? = null) {
        val normalized = MLSStorageGeneration.normalizeDid(userDid)
        synchronized(containerLock(normalized)) {
            if (sessionRevision != null) checkWriteAllowed(normalized, sessionRevision)
            if (!hasCredentialContainer(normalized, sessionRevision)) return
            val nextGen = nextDeviceAuthGeneration(normalized, sessionRevision)
            val editor = prefs(normalized).edit()
            editor.remove(userKey(normalized, KEY_SIGNING))
            editor.remove(userKey(normalized, KEY_SIGNING_PUBLIC))
            editor.remove(userKey(normalized, KEY_MLS_DID))
            editor.remove(userKey(normalized, KEY_DEVICE_UUID))
            editor.remove(userKey(normalized, KEY_SERVER_DEVICE_ID))
            editor.remove(userKey(normalized, KEY_DEVICE_AUTH_ID))
            editor.remove(userKey(normalized, KEY_DEVICE_AUTH_VERSION))
            editor.remove(userKey(normalized, KEY_DEVICE_AUTH_BOUND_AT))
            editor.remove(userKey(normalized, KEY_SERVER_AUTH_GENERATION))
            editor.remove(userKey(normalized, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID))
            editor.remove(userKey(normalized, KEY_DEVICE_RECORD_PUBLISHED_KEY))
            editor.remove(userKey(normalized, KEY_DEVICE_AUTH_JKT))
            editor.remove(userKey(normalized, KEY_EVENT_STREAM_CURSOR))

            // Advance and persist monotonic auth generation to invalidate in-flight network requests
            editor.putLong(userKey(normalized, KEY_DEVICE_AUTH_GENERATION), nextGen)

            val committed = editor.commit()
            if (!committed) {
                throw MLSStorageInitializationException.UnreadableState(
                    "Failed to commit credential clearAll for ${normalized.take(16)}"
                )
            }
            Timber.i("Cleared clean MLS credentials with advanced generation ($nextGen) for ${normalized.take(16)}...")
        }
    }

    private fun userKey(userDid: String, key: String): String =
        MLSStorageGeneration.credentialsItemKey(userDid, key)

    private fun nextDeviceAuthGeneration(userDid: String, sessionRevision: Long? = null): Long =
        deviceAuthGeneration(userDid, sessionRevision).let { if (it == Long.MAX_VALUE) 1L else it + 1L }

    private fun ByteArray.toHex(): String = MLSBlobCrypto.bytesToHex(this)

    private fun String.hexToBytes(): ByteArray = MLSBlobCrypto.hexToBytes(this)
}
