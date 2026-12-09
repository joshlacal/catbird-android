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
    val interfaceSoundsEnabled: Boolean = true,
)

@HiltViewModel
class AccessibilitySettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
    ) : ViewModel() {
        val uiState: StateFlow<AccessibilityUiState> =
            combine(
                settingsRepository.observeRequireAltText(),
                settingsRepository.observeLargeAltBadgeEnabled(),
                settingsRepository.observeHapticsDisabled(),
                settingsRepository.observeInterfaceSoundsEnabled(),
            ) { requireAlt, largeBadge, haptics, interfaceSounds ->
                AccessibilityUiState(
                    requireAltText = requireAlt,
                    largeAltBadgeEnabled = largeBadge,
                    hapticsDisabled = haptics,
                    interfaceSoundsEnabled = interfaceSounds,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue =
                    AccessibilityUiState(
                        requireAltText = settingsRepository.requireAltText,
                        largeAltBadgeEnabled = settingsRepository.largeAltBadgeEnabled,
                        hapticsDisabled = settingsRepository.hapticsDisabled,
                        interfaceSoundsEnabled = settingsRepository.interfaceSoundsEnabled,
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

        fun setInterfaceSoundsEnabled(enabled: Boolean) {
            settingsRepository.interfaceSoundsEnabled = enabled
        }
    }
