package blue.catbird.feature.settings.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ChangePasswordStage {
    REQUEST_CODE,
    CHANGE_PASSWORD,
    DONE,
}

data class ChangePasswordUiState(
    val stage: ChangePasswordStage = ChangePasswordStage.REQUEST_CODE,
    val isProcessing: Boolean = false,
    val error: String? = null,
)

fun formatResetCode(raw: String): String? {
    val clean = raw.filter { it.isLetterOrDigit() }.uppercase()
    return if (clean.length == 10) {
        "${clean.substring(0, 5)}-${clean.substring(5)}"
    } else {
        null
    }
}

@HiltViewModel
class ChangePasswordViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChangePasswordUiState())
    val uiState: StateFlow<ChangePasswordUiState> = _uiState.asStateFlow()

    fun requestCode() {
        val email = accountRepository.accountInfo.value?.email
        if (email.isNullOrBlank()) {
            _uiState.value = _uiState.value.copy(error = "Your email appears to be invalid.")
            return
        }

        _uiState.value = _uiState.value.copy(isProcessing = true, error = null)
        viewModelScope.launch {
            val result = accountRepository.requestPasswordReset(email)
            when (result) {
                is AccountResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        stage = ChangePasswordStage.CHANGE_PASSWORD,
                        isProcessing = false,
                    )
                }
                is AccountResult.Failure -> {
                    _uiState.value = _uiState.value.copy(
                        isProcessing = false,
                        error = if (result.error == AccountError.NETWORK) "Network error. Please check your connection." else "Failed to send reset code. Try again later.",
                    )
                }
            }
        }
    }

    fun skipToCodeEntry() {
        _uiState.value = _uiState.value.copy(
            stage = ChangePasswordStage.CHANGE_PASSWORD,
            error = null,
        )
    }

    fun back() {
        _uiState.value = _uiState.value.copy(
            stage = ChangePasswordStage.REQUEST_CODE,
            error = null,
        )
    }

    fun changePassword(rawCode: String, newPassword: String) {
        val formattedCode = formatResetCode(rawCode)
        if (formattedCode == null) {
            _uiState.value = _uiState.value.copy(
                error = "You have entered an invalid code. It should look like XXXXX-XXXXX."
            )
            return
        }

        if (newPassword.length < 8) {
            _uiState.value = _uiState.value.copy(
                error = "Password must be at least 8 characters long."
            )
            return
        }

        _uiState.value = _uiState.value.copy(isProcessing = true, error = null)
        viewModelScope.launch {
            val result = accountRepository.resetPassword(formattedCode, newPassword)
            when (result) {
                is AccountResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        stage = ChangePasswordStage.DONE,
                        isProcessing = false,
                    )
                }
                is AccountResult.Failure -> {
                    val errorMessage = when (result.error) {
                        AccountError.INVALID_TOKEN -> "This confirmation code is not valid."
                        AccountError.NETWORK -> "Network error. Please check your connection."
                        else -> "Failed to reset password. Please try again."
                    }
                    _uiState.value = _uiState.value.copy(
                        isProcessing = false,
                        error = errorMessage,
                    )
                }
            }
        }
    }

    fun reset() {
        _uiState.value = ChangePasswordUiState()
    }
}
