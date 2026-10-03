package blue.catbird.mls

import android.app.Application
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypted persistent storage for MLS credentials (signing keys, MLS DIDs,
 * device UUIDs). Backs [OrchestratorCredentialCallback] via [MLSPlatformLayer].
 *
 * All values are scoped per user-DID so that switching accounts doesn't leak
 * credentials between identities.
 */
@Singleton
class MLSCredentialStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
) : DeviceAuthBindingStatusStore {
    @Inject
    constructor(appContext: Application) : this({ encryptedPreferences(appContext) })

    companion object {
        private const val PREFS_NAME = "catbird_mls_credentials"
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

        private fun encryptedPreferences(appContext: Application): SharedPreferences {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                appContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }

    private val prefs by lazy(prefsProvider)

    fun storeSigningKey(userDid: String, keyData: ByteArray) {
        prefs.edit().putString(userKey(userDid, KEY_SIGNING), keyData.toHex()).apply()
        Timber.d("MLS signing key stored for ${userDid.take(16)}...")
    }

    fun getSigningKey(userDid: String): ByteArray? =
        prefs.getString(userKey(userDid, KEY_SIGNING), null)?.hexToBytes()

    /** The immutable Ed25519 public key paired with the Rust-owned signer. */
    @Synchronized
    fun storeSigningPublicKey(userDid: String, publicKey: ByteArray) {
        require(publicKey.size == 32) { "Ed25519 public key must be 32 bytes" }
        prefs.edit().putString(userKey(userDid, KEY_SIGNING_PUBLIC), publicKey.toHex()).apply()
    }

    fun getSigningPublicKey(userDid: String): ByteArray? =
        prefs.getString(userKey(userDid, KEY_SIGNING_PUBLIC), null)?.hexToBytes()

    @Synchronized
    fun storeServerAuthGeneration(userDid: String, authGeneration: Long) {
        require(authGeneration > 0L) { "authGeneration must be positive" }
        prefs.edit().putLong(userKey(userDid, KEY_SERVER_AUTH_GENERATION), authGeneration).apply()
    }

    fun getServerAuthGeneration(userDid: String): Long? =
        if (prefs.contains(userKey(userDid, KEY_SERVER_AUTH_GENERATION))) {
            prefs.getLong(userKey(userDid, KEY_SERVER_AUTH_GENERATION), 0L)
        } else null

    @Synchronized
    fun storeDeviceRecordPublished(userDid: String, deviceId: String, publicKey: ByteArray) {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(publicKey.size == 32) { "publicKey must be exactly 32 bytes" }
        prefs.edit()
            .putString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID), deviceId)
            .putString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY), publicKey.toHex())
            .apply()
    }

    fun isDeviceRecordPublished(userDid: String, deviceId: String, publicKey: ByteArray): Boolean {
        val storedDeviceId = prefs.getString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID), null)
        val storedKeyHex = prefs.getString(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY), null)
        return storedDeviceId == deviceId && storedKeyHex != null && storedKeyHex.equals(publicKey.toHex(), ignoreCase = true)
    }

    fun clearDeviceRecordPublished(userDid: String) {
        prefs.edit()
            .remove(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID))
            .remove(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY))
            .apply()
    }

    fun deleteSigningKey(userDid: String) {
        prefs.edit()
            .remove(userKey(userDid, KEY_SIGNING))
            .remove(userKey(userDid, KEY_SIGNING_PUBLIC))
            .apply()
    }

    fun storeMlsDid(userDid: String, mlsDid: String) {
        prefs.edit().putString(userKey(userDid, KEY_MLS_DID), mlsDid).apply()
        Timber.d("MLS DID stored for ${userDid.take(16)}... -> ${mlsDid.take(32)}")
    }

    fun getMlsDid(userDid: String): String? =
        prefs.getString(userKey(userDid, KEY_MLS_DID), null)

    fun storeDeviceUuid(userDid: String, uuid: String) {
        prefs.edit().putString(userKey(userDid, KEY_DEVICE_UUID), uuid).apply()
    }

    fun getDeviceUuid(userDid: String): String? =
        prefs.getString(userKey(userDid, KEY_DEVICE_UUID), null)

    /** The server-issued device id is distinct from the locally minted UUID. */
    fun storeServerDeviceId(userDid: String, deviceId: String) {
        require(deviceId.isNotBlank())
        prefs.edit().putString(userKey(userDid, KEY_SERVER_DEVICE_ID), deviceId).apply()
    }

    fun getServerDeviceId(userDid: String): String? =
        prefs.getString(userKey(userDid, KEY_SERVER_DEVICE_ID), null)

    /**
     * Adapt the legacy Rust callback without guessing: registration persists the
     * server-issued ID into the server slot. The local UUID slot is what listDevices
     * records are matched against and must never be overwritten here.
     *
     * The orchestrator only calls this after enrollDevice succeeded AND it verified
     * the server kept the client-minted ID (it rejects substitution), so on a fresh
     * enrollment the two IDs are identical. If the local slot is still empty, seed
     * it with that ID; otherwise get_device_uuid (which reads the local slot) returns
     * null immediately after enrollment and every device-scoped call goes out without
     * an actorDeviceId (server responds 400 InvalidRequest). An existing, different
     * local UUID is preserved and reported rather than overwritten.
     */
    @Synchronized
    fun storeOrchestratorDeviceId(userDid: String, deviceId: String) {
        storeServerDeviceId(userDid, deviceId)
        val local = getDeviceUuid(userDid)
        when {
            local.isNullOrBlank() -> storeDeviceUuid(userDid, deviceId)
            local != deviceId -> Timber.e(
                "Orchestrator device id differs from existing local device UUID for " +
                    "${userDid.take(16)}...; preserving local UUID"
            )
        }
    }

    fun hasCredentials(userDid: String): Boolean =
        prefs.contains(userKey(userDid, KEY_SIGNING)) &&
            prefs.contains(userKey(userDid, KEY_MLS_DID)) &&
            prefs.contains(userKey(userDid, KEY_DEVICE_UUID))

    @Synchronized
    override fun begin(userDid: String): Long {
        val generation = nextDeviceAuthGeneration(userDid)
        prefs.edit()
            .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), generation)
            .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_JKT))
            .apply()
        return generation
    }

    @Synchronized
    override fun saveIfCurrent(
        userDid: String,
        generation: Long,
        status: DeviceAuthBindingStatus,
    ): Boolean {
        if (deviceAuthGeneration(userDid) != generation) return false
        prefs.edit()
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

    fun getDeviceAuthBinding(userDid: String): DeviceAuthBindingStatus? {
        val deviceId = prefs.getString(userKey(userDid, KEY_DEVICE_AUTH_ID), null) ?: return null
        val versionKey = userKey(userDid, KEY_DEVICE_AUTH_VERSION)
        if (!prefs.contains(versionKey)) return null
        val boundAt = prefs.getString(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT), null) ?: return null
        val jkt = prefs.getString(userKey(userDid, KEY_DEVICE_AUTH_JKT), null)
        return DeviceAuthBindingStatus(deviceId, prefs.getInt(versionKey, 0), boundAt, jkt)
    }

    /** Capture the gateway's DPoP thumbprint only while a server binding exists. */
    @Synchronized
    fun saveObservedDeviceAuthJkt(userDid: String, jkt: String) {
        if (jkt.isBlank() || !prefs.contains(userKey(userDid, KEY_DEVICE_AUTH_ID))) return
        prefs.edit().putString(userKey(userDid, KEY_DEVICE_AUTH_JKT), jkt).apply()
    }

    fun deviceAuthGeneration(userDid: String): Long =
        prefs.getLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), 0L)

    @Synchronized
    private fun invalidateDeviceAuthBinding(userDid: String) {
        prefs.edit()
            .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), nextDeviceAuthGeneration(userDid))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_JKT))
            .apply()
    }

    fun clearDeviceAuthBinding(userDid: String, deviceId: String) {
        require(deviceId.isNotBlank())
        // Any same-account revocation invalidates an in-flight enrollment. This is
        // deliberately conservative because the server owns final device authority.
        invalidateDeviceAuthBinding(userDid)
    }

    fun getEventStreamCursor(userDid: String): String? =
        prefs.getString(userKey(userDid, KEY_EVENT_STREAM_CURSOR), null)

    fun saveEventStreamCursor(userDid: String, cursor: String) {
        prefs.edit().putString(userKey(userDid, KEY_EVENT_STREAM_CURSOR), cursor).apply()
    }

    fun clearEventStreamCursor(userDid: String) {
        prefs.edit().remove(userKey(userDid, KEY_EVENT_STREAM_CURSOR)).apply()
    }

    @Synchronized
    fun clearAll(userDid: String) {
        val generation = nextDeviceAuthGeneration(userDid)
        prefs.edit()
            .remove(userKey(userDid, KEY_SIGNING))
            .remove(userKey(userDid, KEY_SIGNING_PUBLIC))
            .remove(userKey(userDid, KEY_MLS_DID))
            .remove(userKey(userDid, KEY_DEVICE_UUID))
            .remove(userKey(userDid, KEY_SERVER_DEVICE_ID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
            .remove(userKey(userDid, KEY_SERVER_AUTH_GENERATION))
            .remove(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_DEVICE_ID))
            .remove(userKey(userDid, KEY_DEVICE_RECORD_PUBLISHED_KEY))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_JKT))
            .remove(userKey(userDid, KEY_EVENT_STREAM_CURSOR))
            .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), generation)
            .apply()
        Timber.i("Cleared all MLS credentials for ${userDid.take(16)}...")
    }

    private fun userKey(userDid: String, key: String): String = "${userDid}__$key"

    private fun nextDeviceAuthGeneration(userDid: String): Long =
        deviceAuthGeneration(userDid).let { if (it == Long.MAX_VALUE) 1L else it + 1L }

    private fun ByteArray.toHex(): String = MLSBlobCrypto.bytesToHex(this)

    private fun String.hexToBytes(): ByteArray = MLSBlobCrypto.hexToBytes(this)
}
