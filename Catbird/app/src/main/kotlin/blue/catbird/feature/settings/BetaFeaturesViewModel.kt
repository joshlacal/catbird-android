package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.settings.BetaFeature
import blue.catbird.data.settings.FeatureFlags
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class BetaFeaturesUiState(
    val enabled: Boolean = false,
    val isPending: Boolean = false,
    val features: List<BetaFeature> = emptyList(),
    val error: String? = null,
)

@HiltViewModel
class BetaFeaturesViewModel @Inject constructor(
    private val featureFlags: FeatureFlags,
) : ViewModel() {

    val uiState: StateFlow<BetaFeaturesUiState> = featureFlags.observeBetaEnabled()
        .map { enabled ->
            BetaFeaturesUiState(
                enabled = enabled,
                features = featureFlags.targetedBetaFeatures(),
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = BetaFeaturesUiState(
                features = featureFlags.targetedBetaFeatures(),
            ),
        )

    fun setBetaEnabled(enabled: Boolean) {
        featureFlags.setBetaEnabled(enabled)
    }
}
