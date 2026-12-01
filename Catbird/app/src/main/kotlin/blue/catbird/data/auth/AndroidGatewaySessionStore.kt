package blue.catbird.data.auth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import blue.catbird.petrel.auth.gateway.CurrentAccount
import blue.catbird.petrel.auth.gateway.GatewaySessionStorage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Android implementation of [GatewaySessionStorage] and [CurrentAccount]
 * backed by [EncryptedSharedPreferences] so gateway session UUIDs and the
 * current-DID marker are encrypted at rest.
 *
 * File name: `catbird_gateway_sessions` (separate from the MLS credential
 * store so MLS and gateway state have independent lifecycles). Session IDs
 * are keyed `session_{did}`; the current DID is stored under `current_did`.
 */
class AndroidGatewaySessionStore(context: Context) :
    GatewaySessionStorage, CurrentAccount {

    private val mutex = Mutex()

    private val prefs by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    // GatewaySessionStorage ------------------------------------------------

    override suspend fun saveSession(did: String, sessionId: String) = mutex.withLock {
        prefs.edit().putString(sessionKey(did), sessionId).apply()
    }

    override suspend fun getSession(did: String): String? = mutex.withLock {
        prefs.getString(sessionKey(did), null)
    }

    fun peekSession(did: String?): String? {
        val resolvedDid = did?.takeIf { it.isNotBlank() }
            ?: prefs.getString(CURRENT_DID_KEY, null)
            ?: return null
        return prefs.getString(sessionKey(resolvedDid), null)
    }

    override suspend fun deleteSession(did: String) = mutex.withLock {
        prefs.edit().remove(sessionKey(did)).apply()
    }

    override suspend fun getAllDids(): List<String> = mutex.withLock {
        prefs.all.keys
            .filter { it.startsWith(SESSION_PREFIX) }
            .map { it.removePrefix(SESSION_PREFIX) }
    }

    // CurrentAccount -------------------------------------------------------

    override suspend fun getCurrentDid(): String? = mutex.withLock {
        prefs.getString(CURRENT_DID_KEY, null)
    }

    override suspend fun setCurrentDid(did: String?) = mutex.withLock {
        val editor = prefs.edit()
        if (did == null) editor.remove(CURRENT_DID_KEY) else editor.putString(CURRENT_DID_KEY, did)
        editor.apply()
    }

    private fun sessionKey(did: String) = "$SESSION_PREFIX$did"

    private companion object {
        const val PREFS_FILE = "catbird_gateway_sessions"
        const val SESSION_PREFIX = "session_"
        const val CURRENT_DID_KEY = "current_did"
    }
}
