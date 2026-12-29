package blue.catbird.data.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.security.GeneralSecurityException
import javax.inject.Inject
import javax.inject.Singleton

data class Account(
    val did: String,
    val handle: String? = null,
    val avatarUrl: String? = null,
    val hasSession: Boolean = true,
    val displayName: String? = null,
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
class AccountManager
    @Inject
    constructor(
        private val gatewaySessionStore: AndroidGatewaySessionStore,
        private val sessionManager: SessionManager,
    ) {
        private val registryLock = Mutex()

        private val _accounts = MutableStateFlow<List<Account>>(emptyList())
        val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()

        private val _currentDid = MutableStateFlow<String?>(null)
        val currentDid: StateFlow<String?> = _currentDid.asStateFlow()

        // Session restoration calls this before publishing the active account.
        // Keep construction cheap: Hilt can instantiate this on the UI thread.
        suspend fun refresh() =
            withContext(Dispatchers.IO) {
                registryLock.withLock { loadAccounts() }
            }

        private suspend fun loadAccounts() {
            try {
                val dids = gatewaySessionStore.getAllDids()
                val current = gatewaySessionStore.getCurrentDid()
                val metadata = sessionManager.getAccountsMetadata()
                val displayNames = sessionManager.getAccountDisplayNames()

                _accounts.value =
                    dids.map { did ->
                        Account(
                            did = did,
                            handle = metadata[did]?.first,
                            avatarUrl = metadata[did]?.second,
                            hasSession = true,
                            displayName = displayNames[did],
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

        suspend fun upsertAccount(
            did: String,
            handle: String? = null,
            avatarUrl: String? = null,
            displayName: String? = null,
        ) = withContext(Dispatchers.IO) {
            registryLock.withLock {
                val existing = _accounts.value.find { it.did == did }
                val account =
                    Account(
                        did = did,
                        handle = handle ?: existing?.handle,
                        avatarUrl = avatarUrl ?: existing?.avatarUrl,
                        displayName = displayName ?: existing?.displayName,
                    )
                sessionManager.setAccountMetadata(did, account.handle, account.avatarUrl, account.displayName)
                _accounts.value = _accounts.value.filterNot { it.did == did } + account
            }
        }

        suspend fun setCurrent(did: String?) =
            withContext(Dispatchers.IO) {
                registryLock.withLock {
                    gatewaySessionStore.setCurrentDid(did)
                    _currentDid.value = did
                }
            }

        suspend fun removeAccount(did: String) =
            withContext(Dispatchers.IO) {
                registryLock.withLock {
                    gatewaySessionStore.deleteSession(did)
                    sessionManager.removeAccountMetadata(did)
                    val remaining = _accounts.value.filterNot { it.did == did }
                    if (_currentDid.value == did) {
                        val next = remaining.firstOrNull()?.did
                        gatewaySessionStore.setCurrentDid(next)
                        _currentDid.value = next
                    }
                    _accounts.value = remaining
                }
            }

        fun accountByDid(did: String): Account? = _accounts.value.find { it.did == did }
    }
