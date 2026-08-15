package blue.catbird.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class AuthViewModel @Inject constructor(
  private val authRepository: AuthRepository
) : ViewModel() {

  companion object {
    private const val TAG = "AuthViewModel"
  }

  val authState: StateFlow<AuthState> = authRepository.authState

  suspend fun beginLogin(handle: String): String? {
    return try {
      Timber.d("Beginning gateway login for: $handle")
      authRepository.beginGatewayLogin(handle)
    } catch (e: Exception) {
      Timber.e(e, "Failed to begin login")
      null
    }
  }

  fun completeLogin(callbackUrl: String) {
    viewModelScope.launch {
      try {
        Timber.d("Completing gateway login")
        authRepository.completeGatewayLogin(callbackUrl)
      } catch (e: Exception) {
        Timber.e(e, "Failed to complete login")
      }
    }
  }

  fun restoreSession() {
    viewModelScope.launch {
      try {
        Timber.d("Restoring session")
        authRepository.restoreSession()
      } catch (e: Exception) {
        Timber.e(e, "Failed to restore session")
      }
    }
  }

  fun logout() {
    viewModelScope.launch {
      try {
        Timber.d("Logging out")
        authRepository.logout()
      } catch (e: Exception) {
        Timber.e(e, "Failed to logout")
      }
    }
  }
}
