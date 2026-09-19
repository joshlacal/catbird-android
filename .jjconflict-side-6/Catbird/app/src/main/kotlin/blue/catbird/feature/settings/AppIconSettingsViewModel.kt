package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.util.AppIconManager
import blue.catbird.util.AppIconVariant
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class AppIconSettingsUiState(
    val currentVariant: AppIconVariant = AppIconVariant.DEFAULT,
    val variants: List<AppIconVariant> = AppIconVariant.entries,
)

@HiltViewModel
class AppIconSettingsViewModel @Inject constructor(
    private val appIconManager: AppIconManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<AppIconSettingsUiState> = settingsRepository.observeSelectedAppIcon()
        .map { iconId ->
            AppIconSettingsUiState(
                currentVariant = AppIconVariant.fromId(iconId),
                variants = AppIconVariant.entries,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = AppIconSettingsUiState(
                currentVariant = appIconManager.current(),
                variants = AppIconVariant.entries,
            ),
        )

    fun applyVariant(variant: AppIconVariant) {
        appIconManager.apply(variant)
    }
}
