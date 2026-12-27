package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.repository.AllowIncoming
import blue.catbird.data.repository.ChatNotificationPrefs
import blue.catbird.data.repository.ChatSettingsRepository
import blue.catbird.data.repository.defaultEncryptedAllowIncoming
import blue.catbird.domain.error.UiErrorMapper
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
    val encryptedAllowIncoming: AllowIncoming? = null,
    val hasEncryptedDeclaration: Boolean = false,
    val recommendedEncryptedDefault: AllowIncoming = AllowIncoming.FOLLOWING,
    val encryptedError: String? = null,
    val notificationPrefs: ChatNotificationPrefs =
        ChatNotificationPrefs(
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
class ChatSettingsViewModel
    @Inject
    constructor(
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
                val encryptedDeclResult = repository.getEncryptedDeclaration()
                val notifResult = repository.getNotificationPrefs()

                if (declResult.isSuccess) {
                    val bskyAllowIncoming = declResult.getOrThrow()
                    val encryptedAllowIncoming = encryptedDeclResult.getOrNull()
                    _uiState.update {
                        it.copy(
                            allowIncoming = bskyAllowIncoming,
                            encryptedAllowIncoming = encryptedAllowIncoming,
                            hasEncryptedDeclaration = encryptedAllowIncoming != null,
                            recommendedEncryptedDefault = defaultEncryptedAllowIncoming(bskyAllowIncoming),
                            encryptedError = null,
                            notificationPrefs = notifResult.getOrNull() ?: it.notificationPrefs,
                            isLoading = false,
                        )
                    }
                } else {
                    val failure = declResult.exceptionOrNull()
                    Timber.e(failure, "Failed to load chat settings")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = failure ?: IllegalStateException("Failed to load chat settings"),
                            fallbackTitle = "Couldn't load chat settings",
                            fallbackMessage = "We couldn't load your chat settings right now. Please try again.",
                        )
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = mapped.message,
                        )
                    }
                }
            }
        }

        fun setAllowIncoming(allowIncoming: AllowIncoming) {
            val prior = _uiState.value.allowIncoming
            _uiState.update {
                it.copy(
                    allowIncoming = allowIncoming,
                    recommendedEncryptedDefault = defaultEncryptedAllowIncoming(allowIncoming),
                )
            }

            viewModelScope.launch {
                repository.setDeclaration(allowIncoming).fold(
                    onSuccess = {
                        _uiState.update { it.copy(snackbarMessage = "Bluesky DM preferences updated") }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to update allowIncoming declaration")
                        _uiState.update {
                            it.copy(
                                allowIncoming = prior,
                                recommendedEncryptedDefault = defaultEncryptedAllowIncoming(prior),
                                error = "Failed to update chat setting",
                            )
                        }
                    },
                )
            }
        }

        fun setEncryptedAllowIncoming(allowIncoming: AllowIncoming) {
            val prior = _uiState.value.encryptedAllowIncoming
            _uiState.update { it.copy(encryptedAllowIncoming = allowIncoming, encryptedError = null) }

            viewModelScope.launch {
                repository.setEncryptedDeclaration(allowIncoming).fold(
                    onSuccess = {
                        _uiState.update {
                            it.copy(
                                hasEncryptedDeclaration = true,
                                snackbarMessage = "Encrypted chat preferences updated",
                            )
                        }
                    },
                    onFailure = { err ->
                        Timber.e(err, "Failed to update encrypted chat declaration")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = err,
                                fallbackTitle = "Couldn't update encrypted chat setting",
                                fallbackMessage = "We couldn't update your encrypted chat setting right now. Please try again.",
                            )
                        _uiState.update {
                            it.copy(
                                encryptedAllowIncoming = prior,
                                encryptedError = mapped.message,
                                snackbarMessage = mapped.message,
                            )
                        }
                    },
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
                    },
                )
            }
        }

        fun clearSnackbar() {
            _uiState.update { it.copy(snackbarMessage = null) }
        }
    }
