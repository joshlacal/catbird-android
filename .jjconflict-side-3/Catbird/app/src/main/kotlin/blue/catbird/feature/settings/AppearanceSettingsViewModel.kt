package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class AppearanceSettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val textSize: TextSize = TextSize.DEFAULT,
)

@HiltViewModel
class AppearanceSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<AppearanceSettingsUiState> = combine(
        settingsRepository.observeTheme(),
        settingsRepository.observeTextSize()
    ) { themeMode, textSize ->
        AppearanceSettingsUiState(themeMode, textSize)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppearanceSettingsUiState(
            themeMode = settingsRepository.themeMode,
            textSize = settingsRepository.textSize
        )
    )

    fun setThemeMode(themeMode: ThemeMode) {
        settingsRepository.themeMode = themeMode
    }

    fun setTextSize(textSize: TextSize) {
        settingsRepository.textSize = textSize
    }
}
