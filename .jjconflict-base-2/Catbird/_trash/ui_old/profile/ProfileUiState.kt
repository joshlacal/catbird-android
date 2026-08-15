package blue.catbird.ui.profile

import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.ProfileDetailed
import java.util.Date

// ─── Profile Screen UI State ────────────────────────────────────────────────

/**
 * Top-level UI state for the profile screen.
 */
sealed class ProfileUiState {
    data object Loading : ProfileUiState()

    data class Success(
        val profile: ProfileDetailed,
        val isOwnProfile: Boolean,
        val selectedTab: FeedTab = FeedTab.POSTS,
        val feedPosts: List<FeedPost> = emptyList(),
        val isFeedLoading: Boolean = false,
        val feedCursor: String? = null,
        val feedHasMore: Boolean = true,
        val isRefreshing: Boolean = false,
        val isFollowLoading: Boolean = false,
        val deviceInfo: DeviceInfoUiState? = null,
        val keyPackageStats: KeyPackageStatsUiState? = null,
    ) : ProfileUiState()

    data class Error(val message: String) : ProfileUiState()
}

/** Author feed tab selector. */
enum class FeedTab(val label: String, val filter: String?) {
    POSTS("Posts", "posts_no_replies"),
    REPLIES("Replies", "posts_with_replies"),
    MEDIA("Media", "posts_with_media"),
    LIKES("Likes", null),
}

// ─── Existing MLS-related state models (unchanged) ──────────────────────────

/**
 * User profile data model for UI (kept for backward compatibility with
 * MLS-specific sections of the own-profile screen).
 */
data class UserProfile(
    val userDid: String,
    val displayName: String,
    val handle: String,
    val avatarUrl: String? = null,
    val bio: String? = null,
    val followersCount: Int = 0,
    val followingCount: Int = 0
) {
    val shortDid: String
        get() = if (userDid.length > 25) {
            "${userDid.take(12)}...${userDid.takeLast(8)}"
        } else {
            userDid
        }
}

data class DeviceInfoUiState(
    val deviceId: String,
    val mlsDid: String,
    val deviceName: String,
    val deviceUuid: String?,
    val registeredAt: Date
) {
    val shortDeviceId: String
        get() = if (deviceId.length > 16) {
            "${deviceId.take(8)}...${deviceId.takeLast(4)}"
        } else {
            deviceId
        }

    val shortMlsDid: String
        get() = if (mlsDid.length > 25) {
            "${mlsDid.take(12)}...${mlsDid.takeLast(8)}"
        } else {
            mlsDid
        }

    val registeredAtFormatted: String
        get() {
            val sdf = java.text.SimpleDateFormat("MMM dd, yyyy 'at' h:mm a", java.util.Locale.getDefault())
            return sdf.format(registeredAt)
        }
}

data class KeyPackageStatsUiState(
    val totalCount: Int,
    val availableCount: Int,
    val consumedCount: Int,
    val expiredCount: Int,
    val lastChecked: Date?
) {
    val needsReplenishment: Boolean
        get() = availableCount < 10

    val healthStatus: HealthStatus
        get() = when {
            availableCount >= 25 -> HealthStatus.HEALTHY
            availableCount >= 10 -> HealthStatus.MODERATE
            availableCount > 0 -> HealthStatus.LOW
            else -> HealthStatus.CRITICAL
        }

    enum class HealthStatus {
        HEALTHY,
        MODERATE,
        LOW,
        CRITICAL
    }

    val lastCheckedFormatted: String
        get() {
            if (lastChecked == null) return "Never"

            val now = System.currentTimeMillis()
            val diff = now - lastChecked.time

            return when {
                diff < 60_000 -> "Just now"
                diff < 3600_000 -> "${diff / 60_000}m ago"
                diff < 86400_000 -> "${diff / 3600_000}h ago"
                else -> {
                    val sdf = java.text.SimpleDateFormat("MMM dd", java.util.Locale.getDefault())
                    sdf.format(lastChecked)
                }
            }
        }
}

// ─── UI Events ──────────────────────────────────────────────────────────────

sealed class ProfileUiEvent {
    data object LoadProfile : ProfileUiEvent()
    data object RefreshProfile : ProfileUiEvent()
    data class UpdateProfile(val displayName: String? = null, val bio: String? = null) : ProfileUiEvent()
    data object Logout : ProfileUiEvent()
    data object NavigateToSettings : ProfileUiEvent()
    data object RefreshKeyPackages : ProfileUiEvent()
    data object ReplenishKeyPackages : ProfileUiEvent()
    data object RecoverFromDesync : ProfileUiEvent()
    data object ToggleFollow : ProfileUiEvent()
    data object ToggleMute : ProfileUiEvent()
    data object ToggleBlock : ProfileUiEvent()
    data class SelectTab(val tab: FeedTab) : ProfileUiEvent()
    data object LoadMoreFeed : ProfileUiEvent()
}
