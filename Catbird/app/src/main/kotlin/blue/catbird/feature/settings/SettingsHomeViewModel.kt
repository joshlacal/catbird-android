package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.FeatureFlags
import blue.catbird.domain.model.ProfileDetailed
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsHomeUiState(
    val currentProfile: ProfileDetailed? = null,
    val accounts: List<Account> = emptyList(),
    val isSigningOut: Boolean = false,
    val betaFeaturesAvailable: Boolean = false,
)

@HiltViewModel
class SettingsHomeViewModel @Inject constructor(
    private val accountManager: AccountManager,
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
    private val featureFlags: FeatureFlags,
) : ViewModel() {

    private val _currentProfile = MutableStateFlow<ProfileDetailed?>(null)
    private val _isSigningOut = MutableStateFlow(false)

    val uiState: StateFlow<SettingsHomeUiState> = combine(
        _currentProfile,
        accountManager.accounts,
        _isSigningOut,
    ) { profile, accounts, isSigningOut ->
        SettingsHomeUiState(
            currentProfile = profile,
            accounts = accounts,
            isSigningOut = isSigningOut,
            betaFeaturesAvailable = featureFlags.betaFeaturesScreenAvailable,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsHomeUiState(
            accounts = accountManager.accounts.value,
            betaFeaturesAvailable = featureFlags.betaFeaturesScreenAvailable,
        ),
    )

    init {
        loadProfile()
    }

    private fun loadProfile() {
        val currentDid = accountManager.currentDid.value
        if (currentDid != null) {
            viewModelScope.launch {
                val result = profileRepository.getProfile(currentDid)
                result.onSuccess {
                    _currentProfile.value = it
                }
            }
        }
    }

    fun signOutAll(onDone: () -> Unit) {
        if (_isSigningOut.value) return
        _isSigningOut.value = true

        viewModelScope.launch {
            try {
                val allAccounts = accountManager.accounts.value
                // Each account is named. Moving the selection and then signing out "the
                // current account" only ever signed out the account that was signed in.
                for (account in allAccounts) {
                    authRepository.logoutAccount(account.did)
                }
                authRepository.logout()
                _isSigningOut.value = false
                onDone()
            } catch (e: Exception) {
                _isSigningOut.value = false
                onDone()
            }
        }
    }
}
