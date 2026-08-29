package blue.catbird.feature.shell.progress

import blue.catbird.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProgressGuideManager @Inject constructor(
    private val settingsRepository: SettingsRepository,
) {
    companion object {
        const val TARGET_FOLLOW_COUNT = 10
    }

    val isGuideActive: Flow<Boolean> = settingsRepository.observeProgressGuideDismissed()
        .map { dismissed -> !dismissed }

    val followCount: Flow<Int> = settingsRepository.observeProgressGuideFollowCount()

    fun recordFollow() {
        val current = settingsRepository.progressGuideFollowCount
        val updated = current + 1
        settingsRepository.progressGuideFollowCount = updated
        if (updated >= TARGET_FOLLOW_COUNT) {
            dismissGuide()
        }
    }

    fun dismissGuide() {
        settingsRepository.progressGuideDismissed = true
    }

    fun resetGuide() {
        settingsRepository.progressGuideDismissed = false
        settingsRepository.progressGuideFollowCount = 0
    }
}
