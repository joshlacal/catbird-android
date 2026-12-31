package blue.catbird.data.auth

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class AccountMetadata(
    val did: String,
    val handle: String? = null,
    val avatarUrl: String? = null,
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
 *
 * Reads are served from an immutable in-memory snapshot (see [Snapshot]) so the
 * dozens of UI call sites that read the active DID never touch Keystore or run
 * AES-GCM on the main thread. This class is the only writer of its store file, so
 * the snapshot is kept exact by write-through on every mutation.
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
        private const val KEY_APPROVING_MEMBER_DID = "approving_member_did"
        private const val KEY_ACCOUNTS_V2 = "accounts_v2"
    }

    private val metadataJson = Json { ignoreUnknownKeys = true }

    private val store: AndroidKeyStoreEncryptedStore by lazy { storeProvider() }

    /**
     * Immutable, fully decoded view of every key this manager owns. Reads are lock-free
     * volatile loads; every write persists to [store] first and then publishes a new
     * snapshot under [lock], so readers never see torn fields or a value that is not on
     * disk. A failed cold load or write leaves the snapshot unset (fail closed).
     */
    private data class Snapshot(
        val did: String?,
        val accessToken: String?,
        val refreshToken: String?,
        val gatewaySessionId: String?,
        val email: String?,
        val handle: String?,
        val approvingMemberDid: String?,
        val accounts: List<AccountMetadata>,
    ) {
        val accountsMap: Map<String, Pair<String?, String?>> =
            accounts.associate { it.did to (it.handle to it.avatarUrl) }

        fun withoutSession(): Snapshot = Snapshot(null, null, null, null, null, null, null, accounts)
    }

    private val lock = Any()

    @Volatile
    private var snapshot: Snapshot? = null

    private fun current(): Snapshot = snapshot ?: synchronized(lock) { snapshot ?: loadLocked().also { snapshot = it } }

    private fun loadLocked(): Snapshot =
        Snapshot(
            did = store.getString(KEY_USER_DID),
            accessToken = store.getString(KEY_ACCESS_TOKEN),
            refreshToken = store.getString(KEY_REFRESH_TOKEN),
            gatewaySessionId = store.getString(KEY_GATEWAY_SESSION_ID),
            email = store.getString(KEY_EMAIL),
            handle = store.getString(KEY_HANDLE),
            approvingMemberDid = store.getString(KEY_APPROVING_MEMBER_DID),
            accounts = decodeAccounts(store.getString(KEY_ACCOUNTS_V2)),
        )

    /**
     * Runs [write] against the store, then publishes [update] applied to the previous
     * snapshot. If the snapshot was never loaded it stays unloaded and the next read
     * loads it from disk. Any failure drops the snapshot so no stale value survives.
     */
    private inline fun mutate(
        crossinline write: () -> Unit,
        crossinline update: (Snapshot) -> Snapshot,
    ) {
        synchronized(lock) {
            var completed = false
            try {
                write()
                snapshot = snapshot?.let(update)
                completed = true
            } finally {
                if (!completed) snapshot = null
            }
        }
    }

    /** Drops the in-memory snapshot so the next read decrypts from the store again. */
    internal fun invalidateCache() {
        synchronized(lock) { snapshot = null }
    }

    fun saveSession(
        did: String,
        accessToken: String? = null,
        refreshToken: String? = null,
        email: String? = null,
        handle: String? = null,
        gatewaySessionId: String? = null,
        approvingMemberDid: String? = null,
    ) {
        mutate(
            write = {
                store.putStrings(
                    mapOf(
                        KEY_USER_DID to did,
                        KEY_ACCESS_TOKEN to accessToken,
                        KEY_REFRESH_TOKEN to refreshToken,
                        KEY_GATEWAY_SESSION_ID to gatewaySessionId,
                        KEY_EMAIL to email,
                        KEY_HANDLE to handle,
                        KEY_APPROVING_MEMBER_DID to approvingMemberDid,
                    ),
                )
            },
            update = {
                Snapshot(
                    did = did,
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    gatewaySessionId = gatewaySessionId,
                    email = email,
                    handle = handle,
                    approvingMemberDid = approvingMemberDid,
                    accounts = it.accounts,
                )
            },
        )
    }

    fun saveGatewaySession(
        did: String,
        gatewaySessionId: String,
        handle: String?,
        approvingMemberDid: String? = null,
    ) {
        saveSession(
            did = did,
            handle = handle,
            gatewaySessionId = gatewaySessionId,
            approvingMemberDid = approvingMemberDid,
        )
    }

    /**
     * Save an OAuth-based session (no gateway session ID needed). Only the DID,
     * handle, and optional approving member DID are rewritten; other stored fields
     * keep their previous values.
     */
    fun saveOAuthSession(
        did: String,
        handle: String?,
        approvingMemberDid: String? = null,
    ) {
        mutate(
            write = {
                store.putStrings(
                    mapOf(
                        KEY_USER_DID to did,
                        KEY_HANDLE to handle,
                        KEY_APPROVING_MEMBER_DID to approvingMemberDid,
                    ),
                )
            },
            update = { it.copy(did = did, handle = handle, approvingMemberDid = approvingMemberDid) },
        )
    }

    fun getGatewaySession(): GatewaySessionData? {
        val snap = current()
        val did = snap.did ?: return null
        val gatewaySessionId = snap.gatewaySessionId ?: return null
        return GatewaySessionData(
            did = did,
            gatewaySessionId = gatewaySessionId,
            handle = snap.handle,
            approvingMemberDid = snap.approvingMemberDid,
        )
    }

    fun hasLegacyTokenSession(): Boolean {
        val snap = current()
        return !snap.accessToken.isNullOrBlank() || !snap.refreshToken.isNullOrBlank()
    }

    fun getSession(): SessionData? {
        val snap = current()
        val did = snap.did ?: return null
        if (snap.gatewaySessionId == null && (snap.accessToken == null || snap.refreshToken == null)) {
            return null
        }
        return SessionData(
            did = did,
            accessToken = snap.accessToken,
            refreshToken = snap.refreshToken,
            gatewaySessionId = snap.gatewaySessionId,
            email = snap.email,
            handle = snap.handle,
            approvingMemberDid = snap.approvingMemberDid,
        )
    }

    /** Returns `true` if [did] is either the active session or present in saved device accounts. */
    fun hasStoredAccount(did: String): Boolean {
        val target = did.trim()
        val snap = current()
        return target.isNotEmpty() &&
            (
                snap.did.equals(target, ignoreCase = true) ||
                    snap.accounts.any { it.did.equals(target, ignoreCase = true) }
            )
    }

    /**
     * Forgets the signed-in session: every key in the file except the saved accounts' display
     * metadata ([KEY_ACCOUNTS_V2]). That list describes all saved accounts, not the one being
     * signed out; each entry leaves through [removeAccountMetadata] when its account is removed.
     */
    fun clearSession() {
        mutate(
            write = { store.removeAllExcept(setOf(KEY_ACCOUNTS_V2)) },
            update = { it.withoutSession() },
        )
    }

    fun getAccessToken(): String? = current().accessToken

    fun getRefreshToken(): String? = current().refreshToken

    // -- Multi-account metadata -------------------------------------------

    private fun decodeAccounts(raw: String?): List<AccountMetadata> {
        raw ?: return emptyList()
        return runCatching { metadataJson.decodeFromString<List<AccountMetadata>>(raw) }
            .getOrDefault(emptyList())
    }

    fun getAccountsMetadata(): Map<String, Pair<String?, String?>> = current().accountsMap

    fun setAccountMetadata(
        did: String,
        handle: String?,
        avatarUrl: String?,
    ) {
        updateAccounts { map -> map[did] = AccountMetadata(did = did, handle = handle, avatarUrl = avatarUrl) }
    }

    fun removeAccountMetadata(did: String) {
        updateAccounts { map -> map.remove(did) }
    }

    private inline fun updateAccounts(change: (MutableMap<String, AccountMetadata>) -> Unit) {
        synchronized(lock) {
            val map = current().accounts.associateBy { it.did }.toMutableMap()
            change(map)
            val accounts = map.values.toList()
            mutate(
                write = { store.putString(KEY_ACCOUNTS_V2, metadataJson.encodeToString(accounts)) },
                update = { it.copy(accounts = accounts) },
            )
        }
    }
}

data class SessionData(
    val did: String,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val gatewaySessionId: String? = null,
    val email: String?,
    val handle: String?,
    val approvingMemberDid: String? = null,
)

data class GatewaySessionData(
    val did: String,
    val gatewaySessionId: String,
    val handle: String?,
    val approvingMemberDid: String? = null,
)
