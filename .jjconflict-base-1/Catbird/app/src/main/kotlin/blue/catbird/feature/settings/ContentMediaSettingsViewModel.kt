package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.ContentLabelPref
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ContentMediaLabelItem(
    val key: String,
    val label: String,
    val pref: ContentLabelPref,
    val isAdultContent: Boolean
)

data class ContentMediaSettingsUiState(
    val adultContentEnabled: Boolean = false,
    val labels: List<ContentMediaLabelItem> = emptyList()
)

@HiltViewModel
class ContentMediaSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository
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
        Triple("spoiler", "Spoiler", false)
    )

    private val labelFlows = standardLabels.map { (key, label, isAdult) ->
        settingsRepository.observeContentLabelPref(key).map { pref ->
            ContentMediaLabelItem(key, label, pref, isAdult)
        }
    }

    val uiState: StateFlow<ContentMediaSettingsUiState> = combine(
        settingsRepository.observeAdultContent(),
        combine(labelFlows) { array ->
            array.toList()
        }
    ) { adultContentEnabled, labels ->
        ContentMediaSettingsUiState(
            adultContentEnabled = adultContentEnabled,
            labels = labels
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ContentMediaSettingsUiState()
    )

    fun setAdultContentEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.adultContentEnabled = enabled
        }
    }

    fun setContentLabelPref(key: String, pref: ContentLabelPref) {
        viewModelScope.launch {
            settingsRepository.setContentLabelPref(key, pref)
        }
    }
}
