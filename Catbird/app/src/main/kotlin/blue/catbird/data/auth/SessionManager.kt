package blue.catbird.data.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.security.GeneralSecurityException

@Serializable
internal data class AccountMetadata(
    val did: String,
    val handle: String? = null,
    val avatarUrl: String? = null
)

/**
 * Manages secure storage of user session data.
 *
 * Gateway session IDs are the canonical Android auth state. Legacy access/refresh
 * token fields are retained only so older installs can be detected and cleaned up
 * during the gateway migration. Multi-account display metadata (handle/avatar)
 * is kept under a separate `accounts_v2` key so the account switcher can render
 * every session without reading per-DID credentials.
 */
class SessionManager internal constructor(
    private val prefsProvider: () -> SharedPreferences,
) {
    constructor(context: Context) : this(
        prefsProvider = { openEncryptedPreferencesFailClosed(context.applicationContext) },
    )

    companion object {
        internal const val PREFS_FILENAME = "catbird_auth_prefs"
        private const val KEY_USER_DID = "user_did"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_GATEWAY_SESSION_ID = "gateway_session_id"
        private const val KEY_EMAIL = "email"
        private const val KEY_HANDLE = "handle"
        private const val KEY_ACCOUNTS_V2 = "accounts_v2"

        private fun openEncryptedPreferencesFailClosed(context: Context): SharedPreferences {
            // Fail closed if AndroidKeyStore / MasterKey initialization fails — never fall back to plaintext.
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return try {
                createEncryptedPrefs(context, masterKey)
            } catch (err: Exception) {
                if (isCorruptedPrefsFileError(err)) {
                    Timber.w(err, "Corrupted encrypted auth prefs detected; resetting file once before failing closed")
                    context.deleteSharedPreferences(PREFS_FILENAME)
                    createEncryptedPrefs(context, masterKey)
                } else {
                    throw err
                }
            }
        }

        private fun createEncryptedPrefs(context: Context, masterKey: MasterKey): SharedPreferences =
            EncryptedSharedPreferences.create(
                context,
                PREFS_FILENAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )

        private fun isCorruptedPrefsFileError(err: Throwable): Boolean {
            var cur: Throwable? = err
            while (cur != null) {
                if (cur is GeneralSecurityException ||
                    cur.javaClass.simpleName == "InvalidProtocolBufferException"
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }
    }

    private val metadataJson = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences by lazy { prefsProvider() }

    fun saveSession(
        did: String,
        accessToken: String? = null,
        refreshToken: String? = null,
        email: String? = null,
        handle: String? = null,
        gatewaySessionId: String? = null
    ) {
        prefs.edit()
            .putString(KEY_USER_DID, did)
            .putString(KEY_ACCESS_TOKEN, accessToken)
            .putString(KEY_REFRESH_TOKEN, refreshToken)
            .putString(KEY_GATEWAY_SESSION_ID, gatewaySessionId)
            .putString(KEY_EMAIL, email)
            .putString(KEY_HANDLE, handle)
            .apply()
    }

    fun saveGatewaySession(
        did: String,
        gatewaySessionId: String,
        handle: String?
    ) {
        saveSession(
            did = did,
            handle = handle,
            gatewaySessionId = gatewaySessionId
        )
    }

    /**
     * Save an OAuth-based session (no gateway session ID needed).
     */
    fun saveOAuthSession(
        did: String,
        handle: String?
    ) {
        prefs.edit()
            .putString(KEY_USER_DID, did)
            .putString(KEY_HANDLE, handle)
            .apply()
    }

    fun getGatewaySession(): GatewaySessionData? {
        val did = prefs.getString(KEY_USER_DID, null) ?: return null
        val gatewaySessionId = prefs.getString(KEY_GATEWAY_SESSION_ID, null) ?: return null
        val handle = prefs.getString(KEY_HANDLE, null)

        return GatewaySessionData(
            did = did,
            gatewaySessionId = gatewaySessionId,
            handle = handle
        )
    }

    fun hasLegacyTokenSession(): Boolean {
        return !prefs.getString(KEY_ACCESS_TOKEN, null).isNullOrBlank() ||
            !prefs.getString(KEY_REFRESH_TOKEN, null).isNullOrBlank()
    }

    fun getSession(): SessionData? {
        val did = prefs.getString(KEY_USER_DID, null) ?: return null
        val access = prefs.getString(KEY_ACCESS_TOKEN, null)
        val refresh = prefs.getString(KEY_REFRESH_TOKEN, null)
        val gatewaySessionId = prefs.getString(KEY_GATEWAY_SESSION_ID, null)
        val email = prefs.getString(KEY_EMAIL, null)
        val handle = prefs.getString(KEY_HANDLE, null)

        if (gatewaySessionId == null && (access == null || refresh == null)) {
            return null
        }

        return SessionData(
            did = did,
            accessToken = access,
            refreshToken = refresh,
            gatewaySessionId = gatewaySessionId,
            email = email,
            handle = handle
        )
    }

    /**
     * Forgets the signed-in session: every key in the file except the saved accounts' display
     * metadata ([KEY_ACCOUNTS_V2]). That list describes all saved accounts, not the one being
     * signed out; each entry leaves through [removeAccountMetadata] when its account is removed.
     */
    fun clearSession() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it != KEY_ACCOUNTS_V2 }.forEach { editor.remove(it) }
        editor.apply()
    }

    fun getAccessToken(): String? {
        return prefs.getString(KEY_ACCESS_TOKEN, null)
    }

    fun getRefreshToken(): String? {
        return prefs.getString(KEY_REFRESH_TOKEN, null)
    }

    // -- Multi-account metadata -------------------------------------------

    private fun readAccountsMetadata(): List<AccountMetadata> {
        val raw = prefs.getString(KEY_ACCOUNTS_V2, null) ?: return emptyList()
        return runCatching { metadataJson.decodeFromString<List<AccountMetadata>>(raw) }
            .getOrDefault(emptyList())
    }

    fun getAccountsMetadata(): Map<String, Pair<String?, String?>> =
        readAccountsMetadata().associate { it.did to (it.handle to it.avatarUrl) }

    fun setAccountMetadata(did: String, handle: String?, avatarUrl: String?) {
        val map = readAccountsMetadata().associateBy { it.did }.toMutableMap()
        map[did] = AccountMetadata(did = did, handle = handle, avatarUrl = avatarUrl)
        persistAccountsMetadata(map.values.toList())
    }

    fun removeAccountMetadata(did: String) {
        val map = readAccountsMetadata().associateBy { it.did }.toMutableMap()
        map.remove(did)
        persistAccountsMetadata(map.values.toList())
    }

    private fun persistAccountsMetadata(accounts: List<AccountMetadata>) {
        prefs.edit().putString(KEY_ACCOUNTS_V2, metadataJson.encodeToString(accounts)).apply()
    }
}

data class SessionData(
    val did: String,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val gatewaySessionId: String? = null,
    val email: String?,
    val handle: String?
)

data class GatewaySessionData(
    val did: String,
    val gatewaySessionId: String,
    val handle: String?
)
