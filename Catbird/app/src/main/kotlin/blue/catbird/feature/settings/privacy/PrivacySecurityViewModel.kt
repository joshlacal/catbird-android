package blue.catbird.feature.settings.privacy

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.account.NotificationDeclarationRepository
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.AppLockTimeout
import blue.catbird.data.settings.LockScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.security.BiometricAuthManager
import blue.catbird.security.BiometricStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class PrivacySecurityUiState(
    val emailAuthFactor: Boolean = false,
    val emailConfirmed: Boolean = false,
    val email: String? = null,
    val allowSubscriptions: String? = null,
    val declarationError: Boolean = false,
    val pwiOptOut: Boolean = false,
    val pwiPending: Boolean = false,
    val twoFaFlow: EmailFlowState = EmailFlowState.Idle,
    val isAppLockEnabled: Boolean = false,
    val appLockTimeout: AppLockTimeout = AppLockTimeout.IMMEDIATELY,
    val lockScope: LockScope = LockScope.ENTIRE_APP,
    val isMlsChatLockEnabled: Boolean = false,
    val biometricStatus: BiometricStatus = BiometricStatus.Available,
)

@HiltViewModel
class PrivacySecurityViewModel
    @Inject
    constructor(
        private val accountRepository: AccountRepository,
        private val notificationDeclarationRepository: NotificationDeclarationRepository,
        private val profileRepository: ProfileRepository,
        private val accountManager: AccountManager,
        private val settingsRepository: SettingsRepository,
        private val biometricAuthManager: BiometricAuthManager,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(PrivacySecurityUiState())
        val uiState: StateFlow<PrivacySecurityUiState> = _uiState.asStateFlow()

        private val _toastEvents = MutableSharedFlow<String>()
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

        private var appLockObserverJob: Job? = null

        init {
            loadData()
        }

        fun loadData() {
            appLockObserverJob?.cancel()
            appLockObserverJob =
                observeAppLockSettings(
                    scope = viewModelScope,
                    settingsRepository = settingsRepository,
                    biometricAuthManager = biometricAuthManager,
                    uiState = _uiState,
                )

            viewModelScope.launch {
                accountRepository.refreshSessionInfo()
            }

            viewModelScope.launch {
                accountRepository.accountInfo.collect { info ->
                    if (info != null) {
                        _uiState.value =
                            _uiState.value.copy(
                                email = info.email,
                                emailConfirmed = info.emailConfirmed,
                                emailAuthFactor = info.emailAuthFactor,
                            )
                    }
                }
            }

            val myDid = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did
            if (myDid != null) {
                viewModelScope.launch {
                    val declResult = notificationDeclarationRepository.get(myDid)
                    when (declResult) {
                        is AccountResult.Success -> {
                            _uiState.value =
                                _uiState.value.copy(
                                    allowSubscriptions = declResult.value,
                                    declarationError = false,
                                )
                        }
                        is AccountResult.Failure -> {
                            _uiState.value =
                                _uiState.value.copy(
                                    allowSubscriptions = NotificationDeclarationRepository.DEFAULT_SUBSCRIPTIONS,
                                    declarationError = true,
                                )
                        }
                    }
                }

                viewModelScope.launch {
                    val recordResult = profileRepository.getSelfProfileRecord()
                    recordResult.onSuccess { record ->
                        val labelsObj = record.record?.get("labels")
                        val values =
                            record.record?.get("labels")?.let {
                                // check if it has !no-unauthenticated
                                it.toString().contains("!no-unauthenticated")
                            } ?: false
                        _uiState.value = _uiState.value.copy(pwiOptOut = values)
                    }
                }
            }
        }

        fun toggle2FA(enable: Boolean) {
            val email = _uiState.value.email
            if (email.isNullOrBlank()) {
                viewModelScope.launch { _toastEvents.emit("No email address found") }
                return
            }

            if (enable) {
                if (!_uiState.value.emailConfirmed) {
                    val msg = "Please verify your email before enabling Two-Factor Authentication."
                    _uiState.update { it.copy(twoFaFlow = EmailFlowState.Error(msg)) }
                    viewModelScope.launch { _toastEvents.emit(msg) }
                    return
                }

                _uiState.update { it.copy(twoFaFlow = EmailFlowState.Sending) }
                viewModelScope.launch {
                    val result =
                        accountRepository.updateEmail(
                            email = email,
                            token = null,
                            emailAuthFactor = true,
                        )
                    when (result) {
                        is AccountResult.Success -> {
                            accountRepository.refreshSessionInfo()
                            _uiState.update { it.copy(twoFaFlow = EmailFlowState.Done) }
                            _toastEvents.emit("Two-Factor Authentication enabled")
                        }
                        is AccountResult.Failure -> {
                            val msg = result.message ?: "Failed to enable 2FA"
                            _uiState.update { it.copy(twoFaFlow = EmailFlowState.Error(msg)) }
                            _toastEvents.emit(msg)
                        }
                    }
                }
            } else {
                // Disabling requires token
                _uiState.update { it.copy(twoFaFlow = EmailFlowState.Sending) }
                viewModelScope.launch {
                    val result = accountRepository.requestEmailUpdate()
                    when (result) {
                        is AccountResult.Success -> {
                            _uiState.update { it.copy(twoFaFlow = EmailFlowState.AwaitingUpdate(result.value)) }
                        }
                        is AccountResult.Failure -> {
                            val msg = result.message ?: "Failed to request 2FA disable code"
                            _uiState.update { it.copy(twoFaFlow = EmailFlowState.Error(msg)) }
                            _toastEvents.emit(msg)
                        }
                    }
                }
            }
        }

        fun submitDisable2FA(token: String) {
            val email = _uiState.value.email ?: return
            _uiState.value = _uiState.value.copy(twoFaFlow = EmailFlowState.Sending)
            viewModelScope.launch {
                val result =
                    accountRepository.updateEmail(
                        email = email,
                        token = token.trim(),
                        emailAuthFactor = false,
                    )
                when (result) {
                    is AccountResult.Success -> {
                        accountRepository.refreshSessionInfo()
                        _uiState.value = _uiState.value.copy(twoFaFlow = EmailFlowState.Done)
                        _toastEvents.emit("Two-Factor Authentication disabled")
                    }
                    is AccountResult.Failure -> {
                        val msg =
                            if (result.error == AccountError.INVALID_TOKEN) {
                                "Invalid or expired token"
                            } else {
                                "Failed to disable 2FA: ${result.message ?: "Try again"}"
                            }
                        _uiState.value = _uiState.value.copy(twoFaFlow = EmailFlowState.Error(msg))
                    }
                }
            }
        }

        fun dismiss2FADialog() {
            _uiState.value = _uiState.value.copy(twoFaFlow = EmailFlowState.Idle)
        }

        fun togglePwiOptOut() {
            val myDid = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did ?: return
            val nextValue = !_uiState.value.pwiOptOut
            _uiState.value = _uiState.value.copy(pwiOptOut = nextValue, pwiPending = true)

            viewModelScope.launch {
                val result = profileRepository.setLoggedOutVisibility(myDid, hidden = nextValue)
                result
                    .onSuccess {
                        _uiState.value = _uiState.value.copy(pwiPending = false)
                    }.onFailure { e ->
                        Timber.e(e, "Failed to update logged-out visibility setting")
                        val mapped =
                            UiErrorMapper.map(
                                throwable = e,
                                fallbackTitle = "Couldn't update visibility setting",
                                fallbackMessage = "We couldn't update your visibility setting right now. Please try again.",
                            )
                        _uiState.value = _uiState.value.copy(pwiOptOut = !nextValue, pwiPending = false)
                        _toastEvents.emit(mapped.message)
                    }
            }
        }

        fun setAllowSubscriptions(value: String) {
            val myDid = accountManager.currentDid.value ?: accountRepository.accountInfo.value?.did ?: return
            val previous = _uiState.value.allowSubscriptions
            _uiState.value = _uiState.value.copy(allowSubscriptions = value)

            viewModelScope.launch {
                val result = notificationDeclarationRepository.set(myDid, value)
                when (result) {
                    is AccountResult.Success -> Unit
                    is AccountResult.Failure -> {
                        _uiState.value = _uiState.value.copy(allowSubscriptions = previous)
                        _toastEvents.emit("Failed to update activity privacy: ${result.message ?: "Try again"}")
                    }
                }
            }
        }

        fun refreshBiometricStatus() {
            _uiState.update { it.copy(biometricStatus = biometricAuthManager.checkBiometricAvailability()) }
        }

        fun setAppLockEnabled(enabled: Boolean) {
            settingsRepository.isAppLockEnabled = enabled
            _uiState.update { it.copy(isAppLockEnabled = enabled) }
        }

        fun setAppLockTimeout(timeout: AppLockTimeout) {
            settingsRepository.appLockTimeout = timeout
            _uiState.update { it.copy(appLockTimeout = timeout) }
        }

        fun setLockScope(scope: LockScope) {
            settingsRepository.lockScope = scope
            _uiState.update { it.copy(lockScope = scope) }
        }

        fun setMlsChatLockEnabled(enabled: Boolean) {
            settingsRepository.isMlsChatLockEnabled = enabled
            _uiState.update { it.copy(isMlsChatLockEnabled = enabled) }
        }
    }

private fun observeAppLockSettings(
    scope: CoroutineScope,
    settingsRepository: SettingsRepository,
    biometricAuthManager: BiometricAuthManager,
    uiState: MutableStateFlow<PrivacySecurityUiState>,
): Job {
    uiState.update {
        it.copy(
            biometricStatus = biometricAuthManager.checkBiometricAvailability(),
            isAppLockEnabled = settingsRepository.isAppLockEnabled,
            appLockTimeout = settingsRepository.appLockTimeout,
            lockScope = settingsRepository.lockScope,
            isMlsChatLockEnabled = settingsRepository.isMlsChatLockEnabled,
        )
    }

    return scope.launch {
        combine(
            settingsRepository.observeIsAppLockEnabled(),
            settingsRepository.observeAppLockTimeout(),
            settingsRepository.observeLockScope(),
            settingsRepository.observeIsMlsChatLockEnabled(),
        ) { enabled, timeout, lockScope, mlsLock ->
            uiState.update {
                it.copy(
                    isAppLockEnabled = enabled,
                    appLockTimeout = timeout,
                    lockScope = lockScope,
                    isMlsChatLockEnabled = mlsLock,
                )
            }
        }.collect {}
    }
}
