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
        private const val KEY_MLS_DID = "mls_did"
        private const val KEY_DEVICE_UUID = "device_uuid"
        private const val KEY_DEVICE_AUTH_ID = "device_auth_id"
        private const val KEY_DEVICE_AUTH_VERSION = "device_auth_version"
        private const val KEY_DEVICE_AUTH_BOUND_AT = "device_auth_bound_at"
        private const val KEY_DEVICE_AUTH_GENERATION = "device_auth_generation"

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

    fun deleteSigningKey(userDid: String) {
        prefs.edit().remove(userKey(userDid, KEY_SIGNING)).apply()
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
            .apply()
        return true
    }

    fun getDeviceAuthBinding(userDid: String): DeviceAuthBindingStatus? {
        val deviceId = prefs.getString(userKey(userDid, KEY_DEVICE_AUTH_ID), null) ?: return null
        val versionKey = userKey(userDid, KEY_DEVICE_AUTH_VERSION)
        if (!prefs.contains(versionKey)) return null
        val boundAt = prefs.getString(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT), null) ?: return null
        return DeviceAuthBindingStatus(deviceId, prefs.getInt(versionKey, 0), boundAt)
    }

    @Synchronized
    private fun invalidateDeviceAuthBinding(userDid: String) {
        prefs.edit()
            .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), nextDeviceAuthGeneration(userDid))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
            .apply()
    }

    fun clearDeviceAuthBinding(userDid: String, deviceId: String) {
        require(deviceId.isNotBlank())
        // Any same-account revocation invalidates an in-flight enrollment. This is
        // deliberately conservative because the server owns final device authority.
        invalidateDeviceAuthBinding(userDid)
    }

    @Synchronized
    fun clearAll(userDid: String) {
        val generation = nextDeviceAuthGeneration(userDid)
        prefs.edit()
            .remove(userKey(userDid, KEY_SIGNING))
            .remove(userKey(userDid, KEY_MLS_DID))
            .remove(userKey(userDid, KEY_DEVICE_UUID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_ID))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_VERSION))
            .remove(userKey(userDid, KEY_DEVICE_AUTH_BOUND_AT))
            .putLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), generation)
            .apply()
        Timber.i("Cleared all MLS credentials for ${userDid.take(16)}...")
    }

    private fun userKey(userDid: String, key: String): String = "${userDid}__$key"

    private fun deviceAuthGeneration(userDid: String): Long =
        prefs.getLong(userKey(userDid, KEY_DEVICE_AUTH_GENERATION), 0L)

    private fun nextDeviceAuthGeneration(userDid: String): Long =
        deviceAuthGeneration(userDid).let { if (it == Long.MAX_VALUE) 1L else it + 1L }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray {
        val len = length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(this[i], 16) shl 4) +
                Character.digit(this[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }
}
