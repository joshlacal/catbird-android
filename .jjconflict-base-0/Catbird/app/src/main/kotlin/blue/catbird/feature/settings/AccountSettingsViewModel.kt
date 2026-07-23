package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountSettingsUiState(
    val handle: String? = null,
    val did: String? = null,
    val serviceHost: String? = null,
    val isLoggingOut: Boolean = false,
)

@HiltViewModel
class AccountSettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AccountSettingsUiState())
    val uiState: StateFlow<AccountSettingsUiState> = _uiState

    init {
        loadAccountInfo()
    }

    private fun loadAccountInfo() {
        val gatewaySession = sessionManager.getGatewaySession()
        val oauthSession = sessionManager.getSession()
        val did = atProtoClient.getDid() ?: gatewaySession?.did ?: oauthSession?.did
        val handle = gatewaySession?.handle ?: oauthSession?.handle

        val serviceHost = runCatching {
            val baseUrl = atProtoClient.networkService.getBaseUrl()
            java.net.URI(baseUrl).host
        }.getOrNull()

        _uiState.value = AccountSettingsUiState(
            handle = handle,
            did = did,
            serviceHost = serviceHost
        )
    }

    fun logout(onSuccess: () -> Unit) {
        if (_uiState.value.isLoggingOut) return
        _uiState.value = _uiState.value.copy(isLoggingOut = true)
        viewModelScope.launch {
            try {
                authRepository.logout()
                _uiState.value = _uiState.value.copy(isLoggingOut = false)
                onSuccess()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isLoggingOut = false)
            }
        }
    }
}
