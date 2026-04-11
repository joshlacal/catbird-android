package blue.catbird.mls

import android.app.Application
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
class MLSCredentialStore @Inject constructor(
    private val appContext: Application,
) {
    companion object {
        private const val PREFS_NAME = "catbird_mls_credentials"
        private const val KEY_SIGNING = "signing_key"
        private const val KEY_MLS_DID = "mls_did"
        private const val KEY_DEVICE_UUID = "device_uuid"
    }

    private val prefs by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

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

    fun clearAll(userDid: String) {
        prefs.edit()
            .remove(userKey(userDid, KEY_SIGNING))
            .remove(userKey(userDid, KEY_MLS_DID))
            .remove(userKey(userDid, KEY_DEVICE_UUID))
            .apply()
        Timber.i("Cleared all MLS credentials for ${userDid.take(16)}...")
    }

    private fun userKey(userDid: String, key: String): String = "${userDid}__$key"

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
