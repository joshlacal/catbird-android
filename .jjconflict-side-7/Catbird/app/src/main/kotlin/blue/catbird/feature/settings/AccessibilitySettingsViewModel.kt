package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class AccessibilityUiState(
    val requireAltText: Boolean = false,
    val largeAltBadgeEnabled: Boolean = false,
    val hapticsDisabled: Boolean = false,
)

@HiltViewModel
class AccessibilitySettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<AccessibilityUiState> = combine(
        settingsRepository.observeRequireAltText(),
        settingsRepository.observeLargeAltBadgeEnabled(),
        settingsRepository.observeHapticsDisabled(),
    ) { requireAlt, largeBadge, haptics ->
        AccessibilityUiState(
            requireAltText = requireAlt,
            largeAltBadgeEnabled = largeBadge,
            hapticsDisabled = haptics,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AccessibilityUiState(
            requireAltText = settingsRepository.requireAltText,
            largeAltBadgeEnabled = settingsRepository.largeAltBadgeEnabled,
            hapticsDisabled = settingsRepository.hapticsDisabled,
        ),
    )

    fun setRequireAltText(enabled: Boolean) {
        settingsRepository.requireAltText = enabled
    }

    fun setLargeAltBadgeEnabled(enabled: Boolean) {
        settingsRepository.largeAltBadgeEnabled = enabled
    }

    fun setHapticsDisabled(disabled: Boolean) {
        settingsRepository.hapticsDisabled = disabled
    }
}
