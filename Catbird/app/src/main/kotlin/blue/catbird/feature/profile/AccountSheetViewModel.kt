package blue.catbird.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountSheetUiState(
    val did: String? = null,
    val handle: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val isLoggingOut: Boolean = false,
)

@HiltViewModel
class AccountSheetViewModel @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val profileRepository: ProfileRepository,
    private val sessionManager: SessionManager,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AccountSheetUiState())
    val uiState: StateFlow<AccountSheetUiState> = _uiState

    init {
        hydrate()
    }

    private fun hydrate() {
        val did = atProtoClient.getDid() ?: sessionManager.getGatewaySession()?.did
        val cachedHandle = sessionManager.getGatewaySession()?.handle
        _uiState.value = _uiState.value.copy(did = did, handle = cachedHandle)
        if (did == null) return

        viewModelScope.launch {
            profileRepository.getProfile(did)
                .onSuccess { profile ->
                    _uiState.value = _uiState.value.copy(
                        did = profile.did,
                        handle = profile.handle,
                        displayName = profile.displayName,
                        avatarUrl = profile.avatarUrl,
                    )
                }
        }
    }

    fun logout(onLoggedOut: () -> Unit) {
        if (_uiState.value.isLoggingOut) return
        _uiState.value = _uiState.value.copy(isLoggingOut = true)
        viewModelScope.launch {
            authRepository.logout()
            _uiState.value = _uiState.value.copy(isLoggingOut = false)
            onLoggedOut()
        }
    }
}
