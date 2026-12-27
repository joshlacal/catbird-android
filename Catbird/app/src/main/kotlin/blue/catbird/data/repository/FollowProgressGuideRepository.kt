package blue.catbird.data.repository

import androidx.compose.runtime.Immutable
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.settings.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class FollowProgressState(
    val followCount: Int = 0,
    val goal: Int = FollowProgressGuideRepository.TARGET_FOLLOWS,
    val isDismissed: Boolean = false,
) {
    val isComplete: Boolean
        get() = followCount >= goal

    val isVisible: Boolean
        get() = !isDismissed && !isComplete

    val progress: Float
        get() = if (goal <= 0) 1f else (followCount.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
}

/**
 * Per-account follow progress tracker backed by [SettingsRepository].
 *
 * Advances whenever the active account follows a user and automatically
 * dismisses the progress guide once [TARGET_FOLLOWS] is reached.
 */
@Singleton
class FollowProgressGuideRepository
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val accountManager: AccountManager,
    ) {
        companion object {
            const val TARGET_FOLLOWS = 10
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        fun observeState(): Flow<FollowProgressState> =
            accountManager.currentDid
                .flatMapLatest { did -> observeStateForDid(did) }
                .distinctUntilChanged()

        fun observeStateForDid(did: String?): Flow<FollowProgressState> =
            combine(
                settingsRepository.observeFollowProgressCount(did),
                settingsRepository.observeFollowProgressDismissed(did),
            ) { count, dismissed ->
                FollowProgressState(
                    followCount = count.coerceIn(0, TARGET_FOLLOWS),
                    goal = TARGET_FOLLOWS,
                    isDismissed = dismissed || count >= TARGET_FOLLOWS,
                )
            }.distinctUntilChanged()

        fun currentState(did: String? = accountManager.currentDid.value): FollowProgressState {
            val count = settingsRepository.getFollowProgressCount(did).coerceIn(0, TARGET_FOLLOWS)
            val dismissed = settingsRepository.isFollowProgressDismissed(did) || count >= TARGET_FOLLOWS
            return FollowProgressState(
                followCount = count,
                goal = TARGET_FOLLOWS,
                isDismissed = dismissed,
            )
        }

        fun recordFollow(did: String? = accountManager.currentDid.value): FollowProgressState {
            val targetDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: accountManager.currentDid.value
            val currentCount = settingsRepository.getFollowProgressCount(targetDid)
            val nextCount = (currentCount + 1).coerceAtMost(TARGET_FOLLOWS)
            settingsRepository.setFollowProgressCount(targetDid, nextCount)
            val shouldDismiss = nextCount >= TARGET_FOLLOWS || settingsRepository.isFollowProgressDismissed(targetDid)
            if (nextCount >= TARGET_FOLLOWS) {
                settingsRepository.setFollowProgressDismissed(targetDid, true)
            }
            return FollowProgressState(
                followCount = nextCount,
                goal = TARGET_FOLLOWS,
                isDismissed = shouldDismiss,
            )
        }

        fun dismiss(did: String? = accountManager.currentDid.value) {
            val targetDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: accountManager.currentDid.value
            settingsRepository.setFollowProgressDismissed(targetDid, true)
        }
    }
