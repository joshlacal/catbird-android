package blue.catbird.data.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.security.GeneralSecurityException
import javax.inject.Inject
import javax.inject.Singleton

data class Account(
    val did: String,
    val handle: String? = null,
    val avatarUrl: String? = null,
    val hasSession: Boolean = true
)

/**
 * Multi-account session registry. Owns the account list and current-DID
 * pointer that the account switcher and every per-DID database consumer rely
 * on. Session *credentials* live in [AndroidGatewaySessionStore]; this class
 * tracks the account set plus lightweight display metadata (handle/avatar).
 *
 * Normative: this is the only account-list / switch API in the program.
 */
@Singleton
class AccountManager @Inject constructor(
    private val gatewaySessionStore: AndroidGatewaySessionStore,
    private val sessionManager: SessionManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()

    private val _currentDid = MutableStateFlow<String?>(null)
    val currentDid: StateFlow<String?> = _currentDid.asStateFlow()

    init {
        load()
    }

    private fun load() {
        try {
            val dids = kotlinx.coroutines.runBlocking { gatewaySessionStore.getAllDids() }
            val current = kotlinx.coroutines.runBlocking { gatewaySessionStore.getCurrentDid() }
            val metadata = sessionManager.getAccountsMetadata()

            _accounts.value = dids.map { did ->
                Account(
                    did = did,
                    handle = metadata[did]?.first,
                    avatarUrl = metadata[did]?.second,
                    hasSession = true
                )
            }
            _currentDid.value = current
        } catch (e: GeneralSecurityException) {
            Timber.e(e, "Encrypted session store unavailable in AccountManager.load(); failing closed")
            _accounts.value = emptyList()
            _currentDid.value = null
        } catch (e: SecurityException) {
            Timber.e(e, "Security error in AccountManager.load(); failing closed")
            _accounts.value = emptyList()
            _currentDid.value = null
        }
    }

    suspend fun refresh() = load()

    suspend fun upsertAccount(did: String, handle: String? = null, avatarUrl: String? = null) {
        val existing = _accounts.value.find { it.did == did }
        val account = Account(
            did = did,
            handle = handle ?: existing?.handle,
            avatarUrl = avatarUrl ?: existing?.avatarUrl,
            hasSession = true
        )
        val updated = _accounts.value.filterNot { it.did == did } + account
        _accounts.value = updated
        sessionManager.setAccountMetadata(did, handle, avatarUrl)
    }

    suspend fun setCurrent(did: String?) {
        gatewaySessionStore.setCurrentDid(did)
        _currentDid.value = did
    }

    suspend fun removeAccount(did: String) {
        gatewaySessionStore.deleteSession(did)
        sessionManager.removeAccountMetadata(did)
        val updated = _accounts.value.filterNot { it.did == did }
        _accounts.value = updated
        if (_currentDid.value == did) {
            val next = updated.firstOrNull()?.did
            gatewaySessionStore.setCurrentDid(next)
            _currentDid.value = next
        }
    }

    fun accountByDid(did: String): Account? = _accounts.value.find { it.did == did }
}
