package blue.catbird.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VerificationSettingsUiState(
    val loading: Boolean = true,
    val hideBadges: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class VerificationSettingsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {
    private val saving = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)
    private val loaded = MutableStateFlow(false)

    val uiState: StateFlow<VerificationSettingsUiState> =
        combine(preferencesRepository.preferences, saving, error, loaded) { prefs, isSaving, err, isLoaded ->
            VerificationSettingsUiState(
                loading = !isLoaded,
                hideBadges = prefs.verificationHideBadges,
                saving = isSaving,
                error = err,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VerificationSettingsUiState())

    init {
        viewModelScope.launch {
            preferencesRepository.refresh()
            loaded.value = true
        }
    }

    fun setHideBadges(hide: Boolean) {
        viewModelScope.launch {
            saving.value = true
            preferencesRepository.setVerificationHideBadges(hide)
                .onFailure { error.value = "Couldn't save verification settings" }
            saving.value = false
        }
    }

    fun clearError() {
        error.value = null
    }
}
