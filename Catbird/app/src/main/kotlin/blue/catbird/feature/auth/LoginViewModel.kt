package blue.catbird.feature.auth

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.mls.InitiatorQrState
import blue.catbird.mls.QrRendezvousCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class LoginUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val authUrl: String? = null,
    val isAuthenticated: Boolean = false,
    /** A sign-out left encrypted chat files on this device that could not be deleted. */
    val localWipeIncomplete: Boolean = false,
    /** Pending starter pack opened while signed out; resumes automatically after OAuth. */
    val pendingStarterPack: PendingStarterPackContext? = null,
    /** True when opened modally from settings to add a secondary account without signing out. */
    val isAddingAccount: Boolean = false,
    val mode: LoginMode = LoginMode.SIGN_IN,
    val selectedProvider: AccountProvider = AccountProvider.Bluesky,
    val customPdsUrl: String = "",
    val customPdsError: String? = null,
    val showQrLoginDialog: Boolean = false,
    val qrLoginState: InitiatorQrState = InitiatorQrState.Idle,
)

@HiltViewModel
class LoginViewModel private constructor(
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository?,
    private val qrCoordinator: QrRendezvousCoordinator?,
    private val isAddingAccountMode: Boolean,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {
    @Inject
    constructor(
        authRepository: AuthRepository,
        settingsRepository: SettingsRepository,
        qrCoordinator: QrRendezvousCoordinator,
        savedStateHandle: SavedStateHandle,
    ) : this(
        authRepository = authRepository,
        settingsRepository = settingsRepository,
        qrCoordinator = qrCoordinator,
        isAddingAccountMode = savedStateHandle.get<Boolean>(ARG_ADD_ACCOUNT) == true,
        marker = Unit,
    )

    internal constructor(
        authRepository: AuthRepository,
        isAddingAccount: Boolean = false,
        qrCoordinator: QrRendezvousCoordinator? = null,
    ) : this(authRepository, null, qrCoordinator, isAddingAccount, Unit)

    private var qrLoginJob: Job? = null

    private val initialActiveDid: String? =
        (authRepository.authState.value as? AuthState.Authenticated)?.did
    private var awaitingAddAccountCallback: Boolean = false
    private var sawCallbackLoading: Boolean = false

    private val _uiState =
        MutableStateFlow(
            LoginUiState(
                localWipeIncomplete = authRepository.incompleteWipeNotice.value != null,
                pendingStarterPack = settingsRepository?.pendingStarterPack,
                isAddingAccount = isAddingAccountMode,
            ),
        )
    val uiState: StateFlow<LoginUiState> = _uiState

    init {
        viewModelScope.launch {
            authRepository.authState.collect { authState ->
                when (authState) {
                    is AuthState.Authenticated -> {
                        if (isAddingAccountMode) {
                            val completedNewAuth =
                                awaitingAddAccountCallback &&
                                    (sawCallbackLoading || authState.did != initialActiveDid)
                            if (completedNewAuth) {
                                awaitingAddAccountCallback = false
                                sawCallbackLoading = false
                                _uiState.update {
                                    it.copy(isLoading = false, isAuthenticated = true, error = null)
                                }
                            }
                        } else {
                            _uiState.update {
                                it.copy(isLoading = false, isAuthenticated = true, error = null)
                            }
                        }
                    }
                    is AuthState.OAuthLoginRequired ->
                        _uiState.update {
                            it.copy(isLoading = false, authUrl = authState.authUrl)
                        }
                    is AuthState.AuthenticationFailed -> {
                        awaitingAddAccountCallback = false
                        sawCallbackLoading = false
                        _uiState.update {
                            it.copy(isLoading = false, error = authState.error)
                        }
                    }
                    is AuthState.Loading -> {
                        if (isAddingAccountMode && awaitingAddAccountCallback) {
                            sawCallbackLoading = true
                        }
                        _uiState.update {
                            it.copy(isLoading = true, error = null)
                        }
                    }
                    is AuthState.Unauthenticated -> {}
                }
            }
        }
        viewModelScope.launch {
            authRepository.incompleteWipeNotice.collect { notice ->
                _uiState.update { it.copy(localWipeIncomplete = notice != null) }
            }
        }
        settingsRepository?.let { repo ->
            viewModelScope.launch {
                repo.observePendingStarterPack().collect { pending ->
                    _uiState.update { it.copy(pendingStarterPack = pending) }
                }
            }
        }
    }

    fun dismissLocalWipeNotice() {
        authRepository.acknowledgeIncompleteWipe()
    }

    fun dismissPendingStarterPack() {
        settingsRepository?.pendingStarterPack = null
        _uiState.update { it.copy(pendingStarterPack = null) }
    }

    fun setMode(mode: LoginMode) {
        _uiState.update {
            it.copy(
                mode = mode,
                error = null,
                customPdsError = null,
            )
        }
    }

    fun selectProvider(provider: AccountProvider) {
        _uiState.update {
            it.copy(
                selectedProvider = provider,
                error = null,
                customPdsError =
                    if (provider == AccountProvider.Custom && it.customPdsUrl.isNotBlank()) {
                        validateCustomPdsError(it.customPdsUrl)
                    } else {
                        null
                    },
            )
        }
    }

    fun updateCustomPdsUrl(url: String) {
        _uiState.update {
            it.copy(
                customPdsUrl = url,
                error = null,
                customPdsError = if (url.isBlank()) null else validateCustomPdsError(url),
            )
        }
    }

    fun consumeAuthUrl() {
        _uiState.update { it.copy(authUrl = null) }
    }

    /**
     * Restores the previously active account's [AuthState.Authenticated] if an add-account
     * OAuth callback failed or was canceled before completing, so dismissing the modal
     * never signs the active user out.
     */
    fun onCancelAddAccount() {
        if (!isAddingAccountMode || _uiState.value.isAuthenticated) return
        awaitingAddAccountCallback = false
        sawCallbackLoading = false
        initialActiveDid?.let { did ->
            authRepository.restoreActiveSessionAfterCancelledAddAccount(did)
        }
    }

    override fun onCleared() {
        qrLoginJob?.cancel()
        onCancelAddAccount()
    }

    /**
     * Starts hybrid-PQ QR-assisted sign-in & encrypted chat handoff on this new device.
     * Displays a QR code, shows the 2-digit transcript check code once scanned on an existing
     * trusted device, stages any Partridge E2EE handoff, and launches standard ATProto PAR/PKCE
     * OAuth prefilled with the account DID (with Partridge/Spaces scopes bundled upfront).
     */
    fun startQrLogin() {
        val coordinator = qrCoordinator
        if (coordinator == null) {
            _uiState.update {
                it.copy(
                    showQrLoginDialog = true,
                    qrLoginState = InitiatorQrState.Failed("QR sign-in is unavailable in this build."),
                )
            }
            return
        }
        qrLoginJob?.cancel()
        _uiState.update {
            it.copy(
                showQrLoginDialog = true,
                qrLoginState = InitiatorQrState.CreatingChannel,
                error = null,
            )
        }
        qrLoginJob =
            viewModelScope.launch {
                coordinator.runInitiatorSession { state ->
                    when (state) {
                        is InitiatorQrState.HandoffComplete -> {
                            _uiState.update {
                                it.copy(
                                    showQrLoginDialog = false,
                                    qrLoginState = state,
                                    isLoading = false,
                                    isAuthenticated = true,
                                    error = null,
                                )
                            }
                        }
                        is InitiatorQrState.ContinueWithStandardOAuth -> {
                            _uiState.update {
                                it.copy(
                                    showQrLoginDialog = false,
                                    qrLoginState = InitiatorQrState.Idle,
                                    error = null,
                                )
                            }
                            login(state.did)
                        }
                        else -> {
                            _uiState.update { it.copy(qrLoginState = state) }
                        }
                    }
                }
            }
    }

    fun cancelQrLogin() {
        qrLoginJob?.cancel()
        qrLoginJob = null
        _uiState.update {
            it.copy(
                showQrLoginDialog = false,
                qrLoginState = InitiatorQrState.Idle,
            )
        }
    }

    fun login(handle: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                if (isAddingAccountMode) {
                    awaitingAddAccountCallback = true
                    sawCallbackLoading = false
                    val url = authRepository.beginAddAccountGatewayLogin(handle)
                    _uiState.update { it.copy(isLoading = false, authUrl = url) }
                } else {
                    authRepository.login(handle, "")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Login failed")
                awaitingAddAccountCallback = false
                sawCallbackLoading = false
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't sign in",
                        fallbackMessage = "We couldn't sign you in right now. Please try again.",
                    )
                _uiState.update { it.copy(isLoading = false, error = mapped.message) }
            }
        }
    }

    fun signUp() {
        val snapshot = _uiState.value
        val resolvedPdsUrl =
            when (snapshot.selectedProvider) {
                AccountProvider.Custom -> {
                    val validated = AccountProvider.validateCustomPdsUrl(snapshot.customPdsUrl)
                    if (validated == null) {
                        _uiState.update {
                            it.copy(customPdsError = "Enter a valid HTTPS server address.")
                        }
                        return
                    }
                    validated
                }
                else -> snapshot.selectedProvider.pdsUrl
            }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, customPdsError = null) }
            try {
                if (isAddingAccountMode) {
                    awaitingAddAccountCallback = true
                    sawCallbackLoading = false
                }
                val url =
                    authRepository.beginGatewaySignUp(
                        pdsUrl = resolvedPdsUrl,
                        preserveActiveSession = isAddingAccountMode,
                    )
                if (isAddingAccountMode) {
                    _uiState.update { it.copy(isLoading = false, authUrl = url) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Sign up failed")
                awaitingAddAccountCallback = false
                sawCallbackLoading = false
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't create account",
                        fallbackMessage = "We couldn't start account creation right now. Please try again.",
                    )
                _uiState.update { it.copy(isLoading = false, error = mapped.message) }
            }
        }
    }

    fun completeOAuth(callbackUrl: String) {
        viewModelScope.launch {
            try {
                if (isAddingAccountMode) {
                    awaitingAddAccountCallback = true
                }
                authRepository.completeOAuthLogin(callbackUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "OAuth completion failed")
                awaitingAddAccountCallback = false
                sawCallbackLoading = false
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't finish sign-in",
                        fallbackMessage = "We couldn't complete sign-in right now. Please try again.",
                    )
                _uiState.update { it.copy(isLoading = false, error = mapped.message) }
            }
        }
    }

    private fun validateCustomPdsError(raw: String): String? =
        if (AccountProvider.validateCustomPdsUrl(raw) == null) {
            "Enter a valid HTTPS server address."
        } else {
            null
        }

    companion object {
        const val ARG_ADD_ACCOUNT = "addAccount"
    }
}
