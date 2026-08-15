package blue.catbird.domain.model

/**
 * Detailed profile for display on the profile screen.
 *
 * Maps from [AppBskyActorDefsProfileViewDetailed] (AT Protocol)
 * into a UI-friendly representation.
 */
data class ProfileDetailed(
    val did: String,
    val handle: String,
    val displayName: String?,
    val description: String?,
    val avatarUrl: String?,
    val bannerUrl: String?,
    val followersCount: Int,
    val followsCount: Int,
    val postsCount: Int,
    val isFollowing: Boolean,
    val isFollowedBy: Boolean,
    val followUri: String?,
    val isBlocked: Boolean,
    val blockUri: String?,
    val isMuted: Boolean,
    val labels: List<String>,
    val indexedAt: String?,
) {
    /** True when viewing your own profile. */
    val isOwnProfile: Boolean get() = false // set by caller

    val displayHandle: String get() = if (handle.startsWith("@")) handle else "@$handle"
}

/**
 * A page of profiles returned from followers / following endpoints.
 */
data class FollowPage(
    val profiles: List<ProfileView>,
    val cursor: String?,
    val hasMore: Boolean,
)

/**
 * Lightweight profile view used in follower/following lists.
 */
data class ProfileView(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val description: String?,
    val isFollowing: Boolean,
    val followUri: String?,
    val isFollowedBy: Boolean,
)
