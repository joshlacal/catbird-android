package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.AllowIncoming
import blue.catbird.data.repository.ChatNotificationPrefs
import blue.catbird.data.repository.ChatSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class ChatSettingsUiState(
    val allowIncoming: AllowIncoming = AllowIncoming.FOLLOWING,
    val notificationPrefs: ChatNotificationPrefs = ChatNotificationPrefs(
        newMessagesPush = true,
        newMessagesList = true,
        requestsPush = true,
        requestsList = true,
    ),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val snackbarMessage: String? = null,
)

@HiltViewModel
class ChatSettingsViewModel @Inject constructor(
    private val repository: ChatSettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatSettingsUiState())
    val uiState: StateFlow<ChatSettingsUiState> = _uiState.asStateFlow()

    init {
        loadSettings()
    }

    fun loadSettings() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val declResult = repository.getDeclaration()
            val notifResult = repository.getNotificationPrefs()

            if (declResult.isSuccess) {
                _uiState.update {
                    it.copy(
                        allowIncoming = declResult.getOrThrow(),
                        notificationPrefs = notifResult.getOrNull() ?: it.notificationPrefs,
                        isLoading = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = declResult.exceptionOrNull()?.message ?: "Failed to load chat settings",
                    )
                }
            }
        }
    }

    fun setAllowIncoming(allowIncoming: AllowIncoming) {
        val prior = _uiState.value.allowIncoming
        _uiState.update { it.copy(allowIncoming = allowIncoming) }

        viewModelScope.launch {
            repository.setDeclaration(allowIncoming).fold(
                onSuccess = {
                    _uiState.update { it.copy(snackbarMessage = "Chat preferences updated") }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to update allowIncoming declaration")
                    _uiState.update {
                        it.copy(
                            allowIncoming = prior,
                            error = "Failed to update chat setting",
                        )
                    }
                }
            )
        }
    }

    fun updateNotificationPrefs(prefs: ChatNotificationPrefs) {
        val prior = _uiState.value.notificationPrefs
        _uiState.update { it.copy(notificationPrefs = prefs) }

        viewModelScope.launch {
            repository.setNotificationPrefs(prefs).fold(
                onSuccess = {
                    _uiState.update { it.copy(snackbarMessage = "Notification preferences updated") }
                },
                onFailure = { err ->
                    Timber.e(err, "Failed to update chat notification preferences")
                    _uiState.update {
                        it.copy(
                            notificationPrefs = prior,
                            error = "Failed to update notification setting",
                        )
                    }
                }
            )
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
