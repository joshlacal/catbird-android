package blue.catbird.domain.model

data class ActivitySubscription(
    val post: Boolean,
    val reply: Boolean,
) {
    val isActive: Boolean get() = post || reply
}

typealias ProfileSummary = ProfileView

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
    val createdAt: String? = null,
    val viewer: ProfileViewerState = ProfileViewerState.EMPTY,
    val associated: ProfileAssociated = ProfileAssociated.EMPTY,
    val knownFollowersPreview: KnownFollowersPreview? = null,
    val pinnedPostUri: String? = null,
    val pinnedPostCid: String? = null,
    val verification: VerificationState? = null,
    val labels: List<String> = emptyList(),
    val labelValues: List<LabelValue> = emptyList(),
    val indexedAt: String? = null,
    val status: LiveStatus? = null,
) {
    /** True when viewing your own profile. */
    val isOwnProfile: Boolean get() = false // set by caller

    val displayHandle: String get() = if (handle.startsWith("@")) handle else "@$handle"

    // Computed properties for backward-compatibility
    val isFollowing: Boolean get() = viewer.following != null
    val isFollowedBy: Boolean get() = viewer.followedBy != null
    val followUri: String? get() = viewer.following
    val isBlocked: Boolean get() = viewer.blocking != null
    val blockUri: String? get() = viewer.blocking
    val isMuted: Boolean get() = viewer.muted
    val allowIncoming: String? get() = associated.chatAllowIncoming
}

data class ProfileViewerState(
    val following: String? = null,
    val followedBy: String? = null,
    val muted: Boolean = false,
    val mutedByList: Boolean = false,
    val mutedOnlyReposts: Boolean = false,
    val blocking: String? = null,
    val blockedBy: Boolean = false,
    val blockingByList: Boolean = false,
    val activitySubscription: ActivitySubscription? = null,
) {
    companion object {
        val EMPTY = ProfileViewerState()
    }
}

data class ProfileAssociated(
    val listsCount: Int = 0,
    val feedgensCount: Int = 0,
    val starterPacksCount: Int = 0,
    val isLabeler: Boolean = false,
    val chatAllowIncoming: String? = null,
    val allowSubscriptions: String? = null,
) {
    companion object {
        val EMPTY = ProfileAssociated()
    }
}

data class KnownFollowersPreview(
    val count: Int,
    val followers: List<ProfileView>,
)

data class VerificationState(
    val verifications: List<VerificationView> = emptyList(),
    val verifiedStatus: String = "none",
    val trustedVerifierStatus: String = "none",
)

data class VerificationView(
    val issuerDid: String,
    val issuerHandle: String?,
    val uri: String,
    val isValid: Boolean,
    val createdAt: String,
)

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
    val isFollowing: Boolean = false,
    val followUri: String? = null,
    val isFollowedBy: Boolean = false,
    val followedBy: String? = null,
    val labels: List<String> = emptyList(),
    val labelValues: List<LabelValue> = emptyList(),
    val status: LiveStatus? = null,
    val activitySubscription: ActivitySubscription? = null,
    val verification: VerificationState? = null,
)
