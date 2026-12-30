package blue.catbird.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.util.FileSaver
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject

sealed class EmailFlowState {
    data object Idle : EmailFlowState()

    data object Sending : EmailFlowState()

    data object AwaitingVerifyCode : EmailFlowState()

    data class AwaitingUpdate(
        val tokenRequired: Boolean,
    ) : EmailFlowState()

    data class Error(
        val message: String,
    ) : EmailFlowState()

    data object Done : EmailFlowState()
}

data class AccountSettingsUiState(
    val handle: String? = null,
    val did: String? = null,
    val serviceHost: String? = null,
    val email: String? = null,
    val emailConfirmed: Boolean = false,
    val emailAuthFactor: Boolean = false,
    val isLoggingOut: Boolean = false,
    val emailFlow: EmailFlowState = EmailFlowState.Idle,
    val birthDate: LocalDate? = null,
    val isExporting: Boolean = false,
)

@HiltViewModel
class AccountSettingsViewModel
    @Inject
    constructor(
        private val accountRepository: AccountRepository,
        private val preferencesRepository: PreferencesRepository,
        private val authRepository: AuthRepository,
        private val sessionManager: SessionManager,
        private val atProtoClient: ATProtoClient,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(AccountSettingsUiState())
        val uiState: StateFlow<AccountSettingsUiState> = _uiState.asStateFlow()

        private val _toastEvents = MutableSharedFlow<String>()
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

        init {
            loadAccountInfo()
            observeSessionInfo()
            observeBirthDate()
        }

        private fun loadAccountInfo() {
            val gatewaySession = sessionManager.getGatewaySession()
            val oauthSession = sessionManager.getSession()
            val did = atProtoClient.getDid() ?: gatewaySession?.did ?: oauthSession?.did
            val handle = gatewaySession?.handle ?: oauthSession?.handle

            val serviceHost =
                runCatching {
                    val baseUrl = atProtoClient.networkService.getBaseUrl()
                    java.net.URI(baseUrl).host
                }.getOrNull()

            _uiState.value =
                _uiState.value.copy(
                    handle = handle,
                    did = did,
                    serviceHost = serviceHost,
                )
        }

        private fun observeSessionInfo() {
            viewModelScope.launch {
                accountRepository.refreshSessionInfo()
            }
            viewModelScope.launch {
                accountRepository.accountInfo.collect { info ->
                    if (info != null) {
                        _uiState.value =
                            _uiState.value.copy(
                                did = info.did,
                                handle = info.handle,
                                email = info.email,
                                emailConfirmed = info.emailConfirmed,
                                emailAuthFactor = info.emailAuthFactor,
                            )
                    }
                }
            }
        }

        private fun observeBirthDate() {
            viewModelScope.launch {
                preferencesRepository.preferences.collect { prefs ->
                    val date = prefs.birthDate?.atZone(ZoneOffset.UTC)?.toLocalDate()
                    _uiState.value = _uiState.value.copy(birthDate = date)
                }
            }
        }

        fun startVerifyEmail() {
            _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Sending)
            viewModelScope.launch {
                val result = accountRepository.requestEmailConfirmation()
                when (result) {
                    is AccountResult.Success -> {
                        _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.AwaitingVerifyCode)
                    }
                    is AccountResult.Failure -> {
                        _uiState.value =
                            _uiState.value.copy(
                                emailFlow = EmailFlowState.Error(result.message ?: "Failed to send verification code."),
                            )
                    }
                }
            }
        }

        fun submitVerifyCode(token: String) {
            val email = _uiState.value.email
            if (email.isNullOrBlank()) {
                _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Error("No email address found."))
                return
            }

            _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Sending)
            viewModelScope.launch {
                val result = accountRepository.confirmEmail(email, token.trim())
                when (result) {
                    is AccountResult.Success -> {
                        accountRepository.refreshSessionInfo()
                        _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Done)
                    }
                    is AccountResult.Failure -> {
                        val msg =
                            if (result.error ==
                                AccountError.INVALID_TOKEN
                            ) {
                                "This confirmation code is not valid."
                            } else {
                                "Verification failed: ${result.message ?: "Try again"}"
                            }
                        _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Error(msg))
                    }
                }
            }
        }

        fun startUpdateEmail() {
            _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Sending)
            viewModelScope.launch {
                val result = accountRepository.requestEmailUpdate()
                when (result) {
                    is AccountResult.Success -> {
                        _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.AwaitingUpdate(result.value))
                    }
                    is AccountResult.Failure -> {
                        _uiState.value =
                            _uiState.value.copy(
                                emailFlow = EmailFlowState.Error(result.message ?: "Failed to initiate email update."),
                            )
                    }
                }
            }
        }

        fun submitUpdateEmail(
            newEmail: String,
            token: String?,
        ) {
            val cleanEmail = newEmail.trim()
            if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
                _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Error("Please enter a valid email address."))
                return
            }

            _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Sending)
            viewModelScope.launch {
                val result = accountRepository.updateEmail(cleanEmail, token?.trim()?.ifBlank { null })
                when (result) {
                    is AccountResult.Success -> {
                        accountRepository.refreshSessionInfo()
                        _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Done)
                    }
                    is AccountResult.Failure -> {
                        val msg =
                            if (result.error ==
                                AccountError.INVALID_TOKEN
                            ) {
                                "Security token is invalid or expired."
                            } else {
                                "Update failed: ${result.message ?: "Try again"}"
                            }
                        _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Error(msg))
                    }
                }
            }
        }

        fun dismissEmailDialog() {
            _uiState.value = _uiState.value.copy(emailFlow = EmailFlowState.Idle)
        }

        fun saveBirthDate(date: LocalDate) {
            viewModelScope.launch {
                val result = preferencesRepository.setBirthDate(date)
                result
                    .onSuccess {
                        _toastEvents.emit("Birthday updated")
                    }.onFailure {
                        _toastEvents.emit("Failed to save birthday")
                    }
            }
        }

        fun exportRepo(context: Context) {
            val did = _uiState.value.did
            if (did.isNullOrBlank()) {
                viewModelScope.launch { _toastEvents.emit("Error: No account DID found") }
                return
            }

            _uiState.value = _uiState.value.copy(isExporting = true)
            viewModelScope.launch {
                val result = accountRepository.downloadRepoCar(did)
                when (result) {
                    is AccountResult.Success -> {
                        try {
                            FileSaver.saveToDownloads(
                                context = context,
                                fileName = "repo.car",
                                mimeType = "application/vnd.ipld.car",
                                bytes = result.value,
                            )
                            _uiState.value = _uiState.value.copy(isExporting = false)
                            _toastEvents.emit("Repository archive saved to Downloads")
                        } catch (e: Exception) {
                            Timber.e(e, "Failed to save CAR file")
                            val mapped =
                                UiErrorMapper.map(
                                    throwable = e,
                                    fallbackTitle = "Couldn't save file",
                                    fallbackMessage = "We couldn't save the repository archive right now. Please try again.",
                                )
                            _uiState.value = _uiState.value.copy(isExporting = false)
                            _toastEvents.emit(mapped.message)
                        }
                    }
                    is AccountResult.Failure -> {
                        _uiState.value = _uiState.value.copy(isExporting = false)
                        _toastEvents.emit("Export failed: ${result.message ?: "Unknown error"}")
                    }
                }
            }
        }

        fun logout(onSuccess: () -> Unit) {
            if (_uiState.value.isLoggingOut) return
            _uiState.value = _uiState.value.copy(isLoggingOut = true)
            viewModelScope.launch {
                try {
                    authRepository.logout()
                    _uiState.value = _uiState.value.copy(isLoggingOut = false)
                    onSuccess()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to sign out")
                    val mapped =
                        UiErrorMapper.map(
                            throwable = e,
                            fallbackTitle = "Couldn't sign out",
                            fallbackMessage = "We couldn't sign you out right now. Please try again.",
                        )
                    _uiState.value = _uiState.value.copy(isLoggingOut = false)
                    _toastEvents.emit(mapped.message)
                }
            }
        }
    }
