package blue.catbird.data.settings

import blue.catbird.BuildConfig
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

data class BetaFeature(val key: String, val name: String, val description: String)

@Singleton
class FeatureFlags @Inject constructor(
    private val settingsRepository: SettingsRepository,
) {
    /** Build-level gate for the Beta features row/route itself. */
    val betaFeaturesScreenAvailable: Boolean = BuildConfig.DEBUG

    fun observeBetaEnabled(): Flow<Boolean> = settingsRepository.observeBetaFeaturesEnabled()

    fun setBetaEnabled(enabled: Boolean) {
        settingsRepository.betaFeaturesEnabled = enabled
    }

    /** Beta-gated features currently targetable in this build; empty is a valid state. */
    fun targetedBetaFeatures(): List<BetaFeature> = emptyList()

    fun isEnabled(key: String): Boolean =
        settingsRepository.betaFeaturesEnabled && targetedBetaFeatures().any { it.key == key }
}
