package blue.catbird.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val authUrl: String? = null,
    val isAuthenticated: Boolean = false,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState

    init {
        viewModelScope.launch {
            authRepository.authState.collect { authState ->
                when (authState) {
                    is AuthState.Authenticated ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false, isAuthenticated = true, error = null,
                        )
                    is AuthState.OAuthLoginRequired ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false, authUrl = authState.authUrl,
                        )
                    is AuthState.AuthenticationFailed ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false, error = authState.error,
                        )
                    is AuthState.Loading ->
                        _uiState.value = _uiState.value.copy(isLoading = true, error = null)
                    is AuthState.Unauthenticated -> {}
                }
            }
        }
    }

    fun login(handle: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                authRepository.login(handle, "")
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, error = e.message)
            }
        }
    }

    fun completeOAuth(callbackUrl: String) {
        viewModelScope.launch {
            try {
                authRepository.completeOAuthLogin(callbackUrl)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false, error = e.message)
            }
        }
    }
}
