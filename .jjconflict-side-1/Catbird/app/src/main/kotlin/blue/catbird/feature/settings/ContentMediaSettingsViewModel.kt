package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ContentMediaLabelItem(
    val key: String,
    val label: String,
    val pref: LabelPreference,
    val isAdultContent: Boolean,
)

data class ContentMediaSettingsUiState(
    val adultContentEnabled: Boolean = false,
    val labels: List<ContentMediaLabelItem> = emptyList(),
    val useInAppBrowser: Boolean = true,
    val autoplayEnabled: Boolean = true,
    val trendingTopicsEnabled: Boolean = true,
    val trendingVideosEnabled: Boolean = true,
)

@HiltViewModel
class ContentMediaSettingsViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val standardLabels = listOf(
        Triple("porn", "Adult Content (Pornography)", true),
        Triple("sexual", "Sexually Suggestive", true),
        Triple("nudity", "Nudity", true),
        Triple("nsfl", "Not Safe For Life", false),
        Triple("gore", "Graphic Violence (Gore)", false),
        Triple("graphic-media", "Graphic Media", false),
        Triple("!hide", "Content Hidden by Moderator", false),
        Triple("!warn", "Content Warning", false),
        Triple("dmca-violation", "DMCA Violation", false),
        Triple("doxxing", "Doxxing", false),
        Triple("spoiler", "Spoiler", false),
    )

    val uiState: StateFlow<ContentMediaSettingsUiState> = combine(
        preferencesRepository.preferences,
        settingsRepository.observeUseInAppBrowser(),
        settingsRepository.observeAutoplayDisabled(),
        settingsRepository.observeTrendingTopicsDisabled(),
        settingsRepository.observeTrendingVideosDisabled(),
    ) { prefs, inAppBrowser, autoplayDisabled, trendingTopicsDisabled, trendingVideosDisabled ->
        val modPrefs = prefs.moderationPrefs
        val items = standardLabels.map { (key, title, isAdult) ->
            val pref = modPrefs.labels[key] ?: if (isAdult && !modPrefs.adultContentEnabled) LabelPreference.HIDE else LabelPreference.WARN
            ContentMediaLabelItem(
                key = key,
                label = title,
                pref = pref,
                isAdultContent = isAdult,
            )
        }
        ContentMediaSettingsUiState(
            adultContentEnabled = modPrefs.adultContentEnabled,
            labels = items,
            useInAppBrowser = inAppBrowser,
            autoplayEnabled = !autoplayDisabled,
            trendingTopicsEnabled = !trendingTopicsDisabled,
            trendingVideosEnabled = !trendingVideosDisabled,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ContentMediaSettingsUiState(
            useInAppBrowser = settingsRepository.useInAppBrowser,
            autoplayEnabled = !settingsRepository.autoplayDisabled,
            trendingTopicsEnabled = !settingsRepository.trendingTopicsDisabled,
            trendingVideosEnabled = !settingsRepository.trendingVideosDisabled,
        ),
    )

    fun setAdultContentEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAdultContentEnabled(enabled)
        }
    }

    fun setContentLabelPref(key: String, pref: LabelPreference) {
        viewModelScope.launch {
            preferencesRepository.setContentLabelPref(label = key, pref = pref, labelerDid = null)
        }
    }

    fun setUseInAppBrowser(enabled: Boolean) {
        settingsRepository.useInAppBrowser = enabled
    }

    fun setAutoplayEnabled(enabled: Boolean) {
        settingsRepository.autoplayDisabled = !enabled
    }

    fun setTrendingTopicsEnabled(enabled: Boolean) {
        settingsRepository.trendingTopicsDisabled = !enabled
    }

    fun setTrendingVideosEnabled(enabled: Boolean) {
        settingsRepository.trendingVideosDisabled = !enabled
    }
}
