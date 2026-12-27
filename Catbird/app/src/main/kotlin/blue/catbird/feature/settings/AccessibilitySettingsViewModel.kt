package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.UiPreferences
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
    val interfaceSoundsEnabled: Boolean = true,
    val reduceMotion: Boolean = false,
    val increaseContrast: Boolean = false,
)

private fun UiPreferences.accessibilityState(requireAltText: Boolean) =
    AccessibilityUiState(
        requireAltText = requireAltText,
        largeAltBadgeEnabled = largeAltBadgeEnabled,
        hapticsDisabled = hapticsDisabled,
        interfaceSoundsEnabled = interfaceSoundsEnabled,
        reduceMotion = reduceMotion,
        increaseContrast = increaseContrast,
    )

@HiltViewModel
class AccessibilitySettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
    ) : ViewModel() {
        val uiState: StateFlow<AccessibilityUiState> =
            combine(
                settingsRepository.observeUiPreferences(),
                settingsRepository.observeRequireAltText(),
            ) { settings, requireAlt ->
                settings.accessibilityState(requireAlt)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = settingsRepository.uiPreferences.accessibilityState(settingsRepository.requireAltText),
            )

        fun setReduceMotion(enabled: Boolean) {
            settingsRepository.reduceMotion = enabled
        }

        fun setIncreaseContrast(enabled: Boolean) {
            settingsRepository.increaseContrast = enabled
        }

        fun setRequireAltText(enabled: Boolean) {
            settingsRepository.requireAltText = enabled
        }

        fun setLargeAltBadgeEnabled(enabled: Boolean) {
            settingsRepository.largeAltBadgeEnabled = enabled
        }

        fun setHapticsDisabled(disabled: Boolean) {
            settingsRepository.hapticsDisabled = disabled
        }

        fun setInterfaceSoundsEnabled(enabled: Boolean) {
            settingsRepository.interfaceSoundsEnabled = enabled
        }
    }
