package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.DarkThemeStyle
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
    val darkThemeStyle: DarkThemeStyle = DarkThemeStyle.DIM,
    val fontFamily: AppFontFamily = AppFontFamily.SYSTEM,
    val accentColor: AccentChoice = AccentChoice.fromString(null),
)

@HiltViewModel
class AppearanceSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<AppearanceSettingsUiState> = combine(
        settingsRepository.observeTheme(),
        settingsRepository.observeTextSize(),
        settingsRepository.observeDarkThemeStyle(),
        settingsRepository.observeFontFamily(),
        settingsRepository.observeAccentColor(),
    ) { themeMode, textSize, darkStyle, fontFamily, accent ->
        AppearanceSettingsUiState(
            themeMode = themeMode,
            textSize = textSize,
            darkThemeStyle = darkStyle,
            fontFamily = fontFamily,
            accentColor = accent,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppearanceSettingsUiState(
            themeMode = settingsRepository.themeMode,
            textSize = settingsRepository.textSize,
            darkThemeStyle = settingsRepository.darkThemeStyle,
            fontFamily = settingsRepository.fontFamily,
            accentColor = settingsRepository.accentColor,
        ),
    )

    fun setThemeMode(themeMode: ThemeMode) {
        settingsRepository.themeMode = themeMode
    }

    fun setTextSize(textSize: TextSize) {
        settingsRepository.textSize = textSize
    }

    fun setDarkThemeStyle(style: DarkThemeStyle) {
        settingsRepository.darkThemeStyle = style
    }

    fun setFontFamily(font: AppFontFamily) {
        settingsRepository.fontFamily = font
    }

    fun setAccentColor(accent: AccentChoice) {
        settingsRepository.accentColor = accent
    }
}
