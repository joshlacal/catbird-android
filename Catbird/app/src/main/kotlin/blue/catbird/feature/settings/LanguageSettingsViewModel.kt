package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.util.AppLocales
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class LanguageSettingsUiState(
    val appLanguage: String = "",
    val primaryLanguage: String = "en",
    val contentLanguages: List<String> = emptyList(),
)

@HiltViewModel
class LanguageSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<LanguageSettingsUiState> = combine(
        settingsRepository.observeAppLanguage(),
        settingsRepository.observePrimaryLanguage(),
        settingsRepository.observeContentLanguages(),
    ) { appLang, primaryLang, contentLangs ->
        LanguageSettingsUiState(
            appLanguage = appLang,
            primaryLanguage = primaryLang,
            contentLanguages = contentLangs,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LanguageSettingsUiState(
            appLanguage = settingsRepository.appLanguage,
            primaryLanguage = settingsRepository.primaryLanguage,
            contentLanguages = settingsRepository.contentLanguages,
        ),
    )

    fun setAppLanguage(tag: String) {
        val sanitized = AppLocales.sanitizeAppLanguageTag(tag)
        settingsRepository.appLanguage = sanitized
        AppLocales.applyAppLanguage(sanitized)
    }

    fun setPrimaryLanguage(tag: String) {
        settingsRepository.primaryLanguage = tag
    }

    fun toggleContentLanguage(tag: String) {
        val current = settingsRepository.contentLanguages.toMutableList()
        if (current.contains(tag)) {
            current.remove(tag)
        } else {
            current.add(tag)
        }
        settingsRepository.contentLanguages = current
    }

    fun setContentLanguages(languages: List<String>) {
        settingsRepository.contentLanguages = languages
    }
}
