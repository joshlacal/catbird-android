package blue.catbird.feature.settings.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.account.AccountError
import blue.catbird.data.account.AccountRepository
import blue.catbird.data.account.AccountResult
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthRepository.Companion.LOCAL_WIPE_INCOMPLETE_MESSAGE
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.LocalWipeOutcome
import blue.catbird.domain.error.UiErrorMapper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

enum class DeleteStep {
    SEND_CODE,
    VERIFY_CODE,
    CONFIRM,
    LOCAL_WIPE_WARNING,
}

data class DangerZoneUiState(
    val deactivatePending: Boolean = false,
    val deleteStep: DeleteStep = DeleteStep.SEND_CODE,
    val deletePending: Boolean = false,
    val error: String? = null,
    val localWipeWarning: String? = null,
    val handle: String? = null,
    val email: String? = null,
)

@HiltViewModel
class DangerZoneViewModel
    @Inject
    constructor(
        private val accountRepository: AccountRepository,
        private val authRepository: AuthRepository,
    ) : ViewModel() {
        // AccountScopedShell replaces this model on a switch. A confirmation can still
        // arrive in the frame before that happens. Never retarget a dialog to the new account.
        private val screenDid = signedInDid
        private val _uiState = MutableStateFlow(DangerZoneUiState())
        val uiState: StateFlow<DangerZoneUiState> = _uiState.asStateFlow()

        init {
            observeAccountInfo()
        }

        private fun observeAccountInfo() {
            val initial = accountRepository.accountInfo.value
            if (initial != null) {
                _uiState.value =
                    _uiState.value.copy(
                        handle = initial.handle,
                        email = initial.email,
                    )
            }
            viewModelScope.launch {
                accountRepository.accountInfo.collect { info ->
                    _uiState.value =
                        _uiState.value.copy(
                            handle = info?.handle,
                            email = info?.email,
                        )
                }
            }
        }

        /**
         * The account this screen acts on: the one that is signed in, as published by
         * [AuthRepository.authState]. Not the session store's selection and not the account
         * details shown here, either of which can name another saved account.
         */
        private val signedInDid: String?
            get() = (authRepository.authState.value as? AuthState.Authenticated)?.did

        private fun activeDialogDid(): String? {
            if (screenDid != null && signedInDid == screenDid) return screenDid
            _uiState.value = _uiState.value.copy(error = "Account session error.")
            return null
        }

        fun clearError() {
            if (activeDialogDid() == null) return
            _uiState.value = _uiState.value.copy(error = null)
        }

        fun acknowledgeLocalWipeWarning(onDone: () -> Unit = {}) {
            _uiState.value =
                _uiState.value.copy(
                    deleteStep = DeleteStep.SEND_CODE,
                    deletePending = false,
                    deactivatePending = false,
                    error = null,
                    localWipeWarning = null,
                )
            onDone()
        }

        fun deactivate(onDone: () -> Unit) {
            if (_uiState.value.deactivatePending) return
            val did = activeDialogDid() ?: return
            _uiState.value =
                _uiState.value.copy(
                    deactivatePending = true,
                    error = null,
                    localWipeWarning = null,
                )

            viewModelScope.launch {
                val result = accountRepository.deactivateAccount(did)
                when (result) {
                    is AccountResult.Success -> {
                        // The purge signs the account out as well. Nothing may follow it: a
                        // sign-out here would have nobody left to name.
                        val purge = authRepository.purgeLocalAccountData(did)
                        val warning = localWipeWarning(purge)
                        if (warning != null) {
                            _uiState.value =
                                _uiState.value.copy(
                                    deactivatePending = false,
                                    error = null,
                                    localWipeWarning = warning,
                                )
                        } else {
                            _uiState.value =
                                _uiState.value.copy(
                                    deactivatePending = false,
                                    error = null,
                                    localWipeWarning = null,
                                )
                            onDone()
                        }
                    }
                    is AccountResult.Failure -> {
                        val errorMessage =
                            if (result.error == AccountError.BAD_TOKEN_SCOPE) {
                                "You are signed in with an App Password. Please sign in with your main password to deactivate."
                            } else {
                                "Failed to deactivate account. Please try again."
                            }
                        _uiState.value =
                            _uiState.value.copy(
                                deactivatePending = false,
                                error = errorMessage,
                            )
                    }
                }
            }
        }

        /**
         * The account is already deactivated or deleted and signed out at this point, so an
         * incomplete local wipe cannot block the flow. It must not pass as a clean one either.
         */
        private fun localWipeWarning(vararg outcomes: LocalWipeOutcome): String? {
            val leftovers = outcomes.filterIsInstance<LocalWipeOutcome.Incomplete>().flatMap { it.leftovers }.distinct()
            if (leftovers.isEmpty()) return null
            Timber.e("Local encrypted chat wipe incomplete after account closure: %s", leftovers.joinToString(", "))
            return LOCAL_WIPE_INCOMPLETE_MESSAGE
        }

        fun sendDeleteCode() {
            if (_uiState.value.deletePending) return
            val did = activeDialogDid() ?: return
            _uiState.value = _uiState.value.copy(deletePending = true, error = null)
            viewModelScope.launch {
                val result = accountRepository.requestAccountDelete(did)
                when (result) {
                    is AccountResult.Success -> {
                        _uiState.value =
                            _uiState.value.copy(
                                deletePending = false,
                                deleteStep = DeleteStep.VERIFY_CODE,
                            )
                    }
                    is AccountResult.Failure -> {
                        _uiState.value =
                            _uiState.value.copy(
                                deletePending = false,
                                error = "Failed to send deletion code: ${result.message ?: "Please try again."}",
                            )
                    }
                }
            }
        }

        fun advanceToConfirm(
            code: String,
            password: String,
        ) {
            if (activeDialogDid() == null) return
            _uiState.value =
                when {
                    code.isBlank() -> _uiState.value.copy(error = "Please enter the deletion code.")
                    password.length < 8 -> _uiState.value.copy(error = "Password must be at least 8 characters.")
                    else -> _uiState.value.copy(deleteStep = DeleteStep.CONFIRM, error = null)
                }
        }

        private suspend fun eraseEncryptedChatDataBeforeDeletion(did: String): Boolean =
            try {
                authRepository.deleteEncryptedChatDataBeforeAccountDeletion(did)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to erase encrypted chat data before account deletion")
                val mapped =
                    UiErrorMapper.map(
                        throwable = e,
                        fallbackTitle = "Couldn't erase encrypted chat data",
                        fallbackMessage = "We couldn't erase your encrypted chat data before account deletion. Please try again.",
                    )
                _uiState.value =
                    _uiState.value.copy(
                        deletePending = false,
                        error = mapped.message,
                    )
                false
            }

        fun confirmDelete(
            code: String,
            password: String,
            onDone: () -> Unit,
        ) {
            if (_uiState.value.deletePending) return
            val did = activeDialogDid() ?: return

            _uiState.value =
                _uiState.value.copy(
                    deletePending = true,
                    error = null,
                    localWipeWarning = null,
                )
            viewModelScope.launch {
                if (!eraseEncryptedChatDataBeforeDeletion(did)) return@launch

                when (val result = accountRepository.deleteAccount(did, password, code)) {
                    is AccountResult.Success -> {
                        // The purge signs the account out as well; see deactivate.
                        val purge = authRepository.purgeLocalAccountData(did)
                        val warning = localWipeWarning(purge)
                        if (warning != null) {
                            _uiState.value =
                                _uiState.value.copy(
                                    deletePending = false,
                                    deleteStep = DeleteStep.LOCAL_WIPE_WARNING,
                                    error = null,
                                    localWipeWarning = warning,
                                )
                        } else {
                            _uiState.value =
                                _uiState.value.copy(
                                    deletePending = false,
                                    error = null,
                                    localWipeWarning = null,
                                )
                            onDone()
                        }
                    }
                    is AccountResult.Failure -> {
                        // The encrypted chat data was erased above, but the account still exists
                        // and stays signed in: let the chat layer work out where that leaves it.
                        try {
                            authRepository.refreshMLSEligibility(did)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.w(e, "Could not re-check encrypted chat eligibility after a failed account deletion")
                        }
                        _uiState.value =
                            _uiState.value.copy(
                                deletePending = false,
                                deleteStep = DeleteStep.VERIFY_CODE,
                                error = "Failed to delete account: ${result.message ?: "Invalid code or password."}",
                            )
                    }
                }
            }
        }

        fun resetDelete() {
            if (activeDialogDid() == null) return
            _uiState.value =
                _uiState.value.copy(
                    deleteStep = DeleteStep.SEND_CODE,
                    deletePending = false,
                    error = null,
                    localWipeWarning = null,
                )
        }
    }
