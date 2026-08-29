package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.LabelerSubscriptionService
import blue.catbird.services.moderation.RegionalModerationAuthorities
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GlobalLabelPrefItem(
    val identifier: String,
    val name: String,
    val description: String,
    val pref: LabelPreference
)

data class ModerationHomeUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val adultContentEnabled: Boolean = false,
    val globalLabelPrefs: List<GlobalLabelPrefItem> = emptyList(),
    val labelers: List<LabelerView> = emptyList(),
    val unavailableLabelerDids: List<String> = emptyList(),
    val isRemovingUnavailable: Boolean = false,
)

@HiltViewModel
class ModerationHomeViewModel @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val labelerSubscriptionService: LabelerSubscriptionService,
) : ViewModel() {

    private val _isRemovingUnavailable = MutableStateFlow(false)

    val uiState: StateFlow<ModerationHomeUiState> = combine(
        preferencesRepository.preferences,
        labelerSubscriptionService.myLabelers,
        _isRemovingUnavailable
    ) { prefs, labelersList, isRemoving ->
        val modPrefs = prefs.moderationPrefs
        val adultEnabled = modPrefs.adultContentEnabled

        val globalItems = listOf(
            GlobalLabelPrefItem(
                identifier = "porn",
                name = "Adult Content",
                description = "Explicit sexual images and videos.",
                pref = modPrefs.labels["porn"] ?: LabelPreference.HIDE
            ),
            GlobalLabelPrefItem(
                identifier = "sexual",
                name = "Sexually Suggestive",
                description = "Does not include nudity.",
                pref = modPrefs.labels["sexual"] ?: LabelPreference.WARN
            ),
            GlobalLabelPrefItem(
                identifier = "graphic-media",
                name = "Graphic Media",
                description = "Media that may be disturbing (gore, violence, etc.).",
                pref = modPrefs.labels["graphic-media"] ?: modPrefs.labels["gore"] ?: LabelPreference.WARN
            ),
            GlobalLabelPrefItem(
                identifier = "nudity",
                name = "Non-sexual Nudity",
                description = "Artistic or other non-sexual nudity.",
                pref = modPrefs.labels["nudity"] ?: LabelPreference.WARN
            ),
        )

        val fetchedDids = labelersList.map { it.did }.toSet()
        val unavailableDids = modPrefs.labelers.filter { did ->
            did !in fetchedDids &&
                did != BSKY_MODERATION_DID &&
                !RegionalModerationAuthorities.isNonConfigurable(did)
        }

        ModerationHomeUiState(
            isLoading = false,
            error = null,
            adultContentEnabled = adultEnabled,
            globalLabelPrefs = globalItems,
            labelers = labelersList,
            unavailableLabelerDids = unavailableDids,
            isRemovingUnavailable = isRemoving
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ModerationHomeUiState(isLoading = true)
    )

    fun setAdultContentEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAdultContentEnabled(enabled)
        }
    }

    fun setGlobalLabelPref(label: String, pref: LabelPreference) {
        viewModelScope.launch {
            preferencesRepository.setContentLabelPref(label, pref, labelerDid = null)
        }
    }

    fun removeUnavailableLabelers() {
        val dids = uiState.value.unavailableLabelerDids
        if (dids.isEmpty()) return
        viewModelScope.launch {
            _isRemovingUnavailable.value = true
            try {
                labelerSubscriptionService.removeUnavailable(dids)
            } finally {
                _isRemovingUnavailable.value = false
            }
        }
    }
}
