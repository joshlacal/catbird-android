package blue.catbird.data.auth

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class AccountMetadata(
    val did: String,
    val handle: String? = null,
    val avatarUrl: String? = null
)

/**
 * Manages secure storage of user session data backed by direct Android Keystore
 * AES-256-GCM encryption ([AndroidKeyStoreEncryptedStore]).
 *
 * Gateway session IDs are the canonical Android auth state. Legacy access/refresh
 * token fields are retained only so older installs can be detected and cleaned up
 * during the gateway migration. Multi-account display metadata (handle/avatar)
 * is kept under a separate `accounts_v2` key so the account switcher can render
 * every session without reading per-DID credentials.
 */
class SessionManager internal constructor(
    private val storeProvider: () -> AndroidKeyStoreEncryptedStore,
) {
    constructor(context: Context) : this(
        storeProvider = {
            AndroidKeyStoreEncryptedStore.create(
                context = context,
                storeName = PREFS_FILENAME_V2,
                keyAlias = KEY_ALIAS,
                legacyEncryptedPrefsName = LEGACY_PREFS_FILENAME,
            )
        },
    )

    companion object {
        internal const val PREFS_FILENAME_V2 = "catbird_auth_prefs_v2"
        internal const val LEGACY_PREFS_FILENAME = "catbird_auth_prefs"
        internal const val KEY_ALIAS = "catbird_auth_session_wrap_v1"
        private const val KEY_USER_DID = "user_did"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_GATEWAY_SESSION_ID = "gateway_session_id"
        private const val KEY_EMAIL = "email"
        private const val KEY_HANDLE = "handle"
        private const val KEY_ACCOUNTS_V2 = "accounts_v2"
    }

    private val metadataJson = Json { ignoreUnknownKeys = true }

    private val store: AndroidKeyStoreEncryptedStore by lazy { storeProvider() }

    fun saveSession(
        did: String,
        accessToken: String? = null,
        refreshToken: String? = null,
        email: String? = null,
        handle: String? = null,
        gatewaySessionId: String? = null
    ) {
        store.putStrings(
            mapOf(
                KEY_USER_DID to did,
                KEY_ACCESS_TOKEN to accessToken,
                KEY_REFRESH_TOKEN to refreshToken,
                KEY_GATEWAY_SESSION_ID to gatewaySessionId,
                KEY_EMAIL to email,
                KEY_HANDLE to handle,
            ),
        )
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
        store.putStrings(
            mapOf(
                KEY_USER_DID to did,
                KEY_HANDLE to handle,
            ),
        )
    }

    fun getGatewaySession(): GatewaySessionData? {
        val did = store.getString(KEY_USER_DID) ?: return null
        val gatewaySessionId = store.getString(KEY_GATEWAY_SESSION_ID) ?: return null
        val handle = store.getString(KEY_HANDLE)

        return GatewaySessionData(
            did = did,
            gatewaySessionId = gatewaySessionId,
            handle = handle
        )
    }

    fun hasLegacyTokenSession(): Boolean {
        return !store.getString(KEY_ACCESS_TOKEN).isNullOrBlank() ||
            !store.getString(KEY_REFRESH_TOKEN).isNullOrBlank()
    }

    fun getSession(): SessionData? {
        val did = store.getString(KEY_USER_DID) ?: return null
        val access = store.getString(KEY_ACCESS_TOKEN)
        val refresh = store.getString(KEY_REFRESH_TOKEN)
        val gatewaySessionId = store.getString(KEY_GATEWAY_SESSION_ID)
        val email = store.getString(KEY_EMAIL)
        val handle = store.getString(KEY_HANDLE)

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
        store.removeAllExcept(setOf(KEY_ACCOUNTS_V2))
    }

    fun getAccessToken(): String? {
        return store.getString(KEY_ACCESS_TOKEN)
    }

    fun getRefreshToken(): String? {
        return store.getString(KEY_REFRESH_TOKEN)
    }

    // -- Multi-account metadata -------------------------------------------

    private fun readAccountsMetadata(): List<AccountMetadata> {
        val raw = store.getString(KEY_ACCOUNTS_V2) ?: return emptyList()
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
        store.putString(KEY_ACCOUNTS_V2, metadataJson.encodeToString(accounts))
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
