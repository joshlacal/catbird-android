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
    val isHydrated: Boolean = false,
) {
    val isComplete: Boolean
        get() = followCount >= goal

    val isVisible: Boolean
        get() = isHydrated && !isDismissed && !isComplete

    val progress: Float
        get() = if (goal <= 0) 1f else (followCount.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
}

/**
 * Per-account follow progress tracker backed by [SettingsRepository].
 *
 * Visibility stays gated until [syncFollowCount] hydrates the account's verified
 * Bluesky follow count. Advances/decrements on in-app follows/unfollows and
 * automatically dismisses the progress guide once [TARGET_FOLLOWS] is reached.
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
                settingsRepository.observeFollowProgressHydrated(did),
            ) { count, dismissed, hydrated ->
                FollowProgressState(
                    followCount = count.coerceIn(0, TARGET_FOLLOWS),
                    goal = TARGET_FOLLOWS,
                    isDismissed = dismissed || count >= TARGET_FOLLOWS,
                    isHydrated = hydrated,
                )
            }.distinctUntilChanged()

        fun currentState(did: String? = accountManager.currentDid.value): FollowProgressState {
            val count = settingsRepository.getFollowProgressCount(did).coerceIn(0, TARGET_FOLLOWS)
            val dismissed = settingsRepository.isFollowProgressDismissed(did) || count >= TARGET_FOLLOWS
            val hydrated = settingsRepository.isFollowProgressHydrated(did)
            return FollowProgressState(
                followCount = count,
                goal = TARGET_FOLLOWS,
                isDismissed = dismissed,
                isHydrated = hydrated,
            )
        }

        fun syncFollowCount(
            did: String? = accountManager.currentDid.value,
            followsCount: Int,
        ): FollowProgressState {
            val targetDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: accountManager.currentDid.value
            val clampedCount = followsCount.coerceIn(0, TARGET_FOLLOWS)
            val shouldDismiss = clampedCount >= TARGET_FOLLOWS || settingsRepository.isFollowProgressDismissed(targetDid)
            settingsRepository.setFollowProgressCount(targetDid, clampedCount)
            settingsRepository.setFollowProgressHydrated(targetDid, true)
            if (clampedCount >= TARGET_FOLLOWS) {
                settingsRepository.setFollowProgressDismissed(targetDid, true)
            }
            return FollowProgressState(
                followCount = clampedCount,
                goal = TARGET_FOLLOWS,
                isDismissed = shouldDismiss,
                isHydrated = true,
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
                isHydrated = settingsRepository.isFollowProgressHydrated(targetDid),
            )
        }

        fun recordUnfollow(did: String? = accountManager.currentDid.value): FollowProgressState {
            val targetDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: accountManager.currentDid.value
            val currentCount = settingsRepository.getFollowProgressCount(targetDid)
            val nextCount = (currentCount - 1).coerceAtLeast(0)
            settingsRepository.setFollowProgressCount(targetDid, nextCount)
            val dismissed = settingsRepository.isFollowProgressDismissed(targetDid) || nextCount >= TARGET_FOLLOWS
            return FollowProgressState(
                followCount = nextCount,
                goal = TARGET_FOLLOWS,
                isDismissed = dismissed,
                isHydrated = settingsRepository.isFollowProgressHydrated(targetDid),
            )
        }

        fun dismiss(did: String? = accountManager.currentDid.value) {
            val targetDid = did?.trim()?.takeIf { it.isNotEmpty() } ?: accountManager.currentDid.value
            settingsRepository.setFollowProgressDismissed(targetDid, true)
        }
    }
