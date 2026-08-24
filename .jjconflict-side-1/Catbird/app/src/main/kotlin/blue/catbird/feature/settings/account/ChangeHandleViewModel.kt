package blue.catbird.feature.settings.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AccountManager
import blue.catbird.util.HandleValidation
import blue.catbird.util.validateServiceHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class HandlePage {
    PROVIDED,
    OWN_DOMAIN,
}

data class ChangeHandleUiState(
    val page: HandlePage = HandlePage.PROVIDED,
    val host: String? = null,
    val serviceInfoError: Boolean = false,
    val subdomain: String = "",
    val validation: HandleValidation? = null,
    val ownDomain: String = "",
    val domainVerified: Boolean = false,
    val didMismatch: String? = null,
    val isPending: Boolean = false,
    val error: String? = null,
    val success: Boolean = false,
    val currentDid: String? = null,
)

@HiltViewModel
class ChangeHandleViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val accountManager: AccountManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChangeHandleUiState())
    val uiState: StateFlow<ChangeHandleUiState> = _uiState.asStateFlow()

    init {
        loadServiceInfo()
    }

    fun loadServiceInfo() {
        val currentDid = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did
        _uiState.value = _uiState.value.copy(
            isPending = true,
            serviceInfoError = false,
            currentDid = currentDid,
        )
        viewModelScope.launch {
            val result = accountRepository.describeServer()
            when (result) {
                is AccountResult.Success -> {
                    val defaultHost = result.value.availableUserDomains.firstOrNull()?.removePrefix(".") ?: "bsky.social"
                    _uiState.value = _uiState.value.copy(
                        host = defaultHost,
                        isPending = false,
                        validation = validateServiceHandle(_uiState.value.subdomain, defaultHost),
                    )
                }
                is AccountResult.Failure -> {
                    _uiState.value = _uiState.value.copy(
                        host = "bsky.social",
                        isPending = false,
                        serviceInfoError = true,
                        validation = validateServiceHandle(_uiState.value.subdomain, "bsky.social"),
                    )
                }
            }
        }
    }

    fun switchPage(page: HandlePage) {
        _uiState.value = _uiState.value.copy(page = page, error = null)
    }

    fun onSubdomainChanged(subdomain: String) {
        val host = _uiState.value.host ?: "bsky.social"
        val validation = validateServiceHandle(subdomain, host)
        _uiState.value = _uiState.value.copy(
            subdomain = subdomain,
            validation = validation,
            error = null,
        )
    }

    fun saveProvidedHandle() {
        val host = _uiState.value.host ?: "bsky.social"
        val fullHandle = "${_uiState.value.subdomain.trim()}.$host"
        val validation = validateServiceHandle(_uiState.value.subdomain, host)

        if (!validation.overall) {
            _uiState.value = _uiState.value.copy(error = "Please enter a valid handle.")
            return
        }

        _uiState.value = _uiState.value.copy(isPending = true, error = null)
        viewModelScope.launch {
            val result = accountRepository.updateHandle(fullHandle)
            when (result) {
                is AccountResult.Success -> {
                    accountRepository.refreshSessionInfo()
                    val did = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did
                    if (did != null) {
                        accountManager.upsertAccount(did, fullHandle)
                    }
                    _uiState.value = _uiState.value.copy(
                        isPending = false,
                        success = true,
                    )
                }
                is AccountResult.Failure -> {
                    val errorMessage = when (result.error) {
                        AccountError.HANDLE_TAKEN -> "Handle already taken."
                        AccountError.HANDLE_RESERVED -> "This handle is reserved."
                        AccountError.HANDLE_TOO_LONG -> "Handle is too long."
                        AccountError.HANDLE_INVALID -> "Invalid handle format."
                        AccountError.RATE_LIMITED -> "Rate limit exceeded. Please wait a minute."
                        AccountError.NETWORK -> "Network error. Please check your connection."
                        else -> "Failed to update handle: ${result.message ?: "Unknown error"}"
                    }
                    _uiState.value = _uiState.value.copy(
                        isPending = false,
                        error = errorMessage,
                    )
                }
            }
        }
    }

    fun onDomainChanged(domain: String) {
        _uiState.value = _uiState.value.copy(
            ownDomain = domain,
            domainVerified = false,
            didMismatch = null,
            error = null,
        )
    }

    fun verifyDomain(useDnsMethod: Boolean = true) {
        val domain = _uiState.value.ownDomain.trim().removePrefix("https://").removePrefix("http://").removeSuffix("/")
        if (domain.isBlank()) {
            _uiState.value = _uiState.value.copy(error = "Please enter a domain name.")
            return
        }

        val myDid = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did
        _uiState.value = _uiState.value.copy(isPending = true, error = null, didMismatch = null)

        viewModelScope.launch {
            val result = accountRepository.resolveHandleToDid(domain)
            when (result) {
                is AccountResult.Success -> {
                    val resolvedDid = result.value
                    if (myDid != null && resolvedDid == myDid) {
                        _uiState.value = _uiState.value.copy(
                            isPending = false,
                            domainVerified = true,
                            didMismatch = null,
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(
                            isPending = false,
                            domainVerified = false,
                            didMismatch = resolvedDid,
                            error = "Domain DID ($resolvedDid) does not match your account DID ($myDid).",
                        )
                    }
                }
                is AccountResult.Failure -> {
                    _uiState.value = _uiState.value.copy(
                        isPending = false,
                        domainVerified = false,
                        error = "Could not resolve domain. Please verify your DNS or file configuration.",
                    )
                }
            }
        }
    }

    fun saveOwnDomainHandle() {
        val domain = _uiState.value.ownDomain.trim().removePrefix("https://").removePrefix("http://").removeSuffix("/")
        if (!_uiState.value.domainVerified) {
            _uiState.value = _uiState.value.copy(error = "Please verify your domain before saving.")
            return
        }

        _uiState.value = _uiState.value.copy(isPending = true, error = null)
        viewModelScope.launch {
            val result = accountRepository.updateHandle(domain)
            when (result) {
                is AccountResult.Success -> {
                    accountRepository.refreshSessionInfo()
                    val did = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did
                    if (did != null) {
                        accountManager.upsertAccount(did, domain)
                    }
                    _uiState.value = _uiState.value.copy(
                        isPending = false,
                        success = true,
                    )
                }
                is AccountResult.Failure -> {
                    _uiState.value = _uiState.value.copy(
                        isPending = false,
                        error = "Failed to update handle to $domain.",
                    )
                }
            }
        }
    }

    fun reset() {
        _uiState.value = ChangeHandleUiState()
        loadServiceInfo()
    }
}
