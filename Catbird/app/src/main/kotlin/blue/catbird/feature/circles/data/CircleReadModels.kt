package blue.catbird.feature.circles.data

import blue.catbird.domain.model.FeedPost

enum class CircleAvailability {
    Available,
    Unsupported,
    Disabled,
    AccessRequired,
    SessionExpired,
    Removed,
}

class CircleAccessRequiredException internal constructor(
    val statusCode: Int = 403,
    val errorCode: String? = null,
) : Exception("This account does not have access to this Circle.")

data class CircleCapabilitiesInfo(
    val availability: CircleAvailability,
    val supportsImages: Boolean = false,
    val supportsEncryptedPosts: Boolean = true,
)

data class CirclePage<T>(
    val items: List<T>,
    val cursor: String?,
)

data class CircleInfo(
    val space: String,
    val name: String,
    val encrypted: Boolean,
    val circleId: String = "",
    val ownerDid: String = "",
    val memberCount: Int = 0,
    val description: String? = null,
    val latestKeyVersion: Long? = null,
)

enum class CircleEligibilityStatus {
    Checking,
    Preliminary,
    Verified,
    Ineligible,
}

data class CircleMemberProfile(
    val did: String,
    val handle: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val isOwner: Boolean = false,
    val hasChatDevice: Boolean = true,
    val hasLabyrinthKeys: Boolean = true,
    val eligibilityNote: String? = null,
    val isUnapprovedOnDevice: Boolean = false,
    val eligibilityStatus: CircleEligibilityStatus = CircleEligibilityStatus.Verified,
) {
    val isEncryptedSelectable: Boolean
        get() =
            (
                eligibilityStatus == CircleEligibilityStatus.Preliminary ||
                    eligibilityStatus == CircleEligibilityStatus.Verified
            ) &&
                hasChatDevice &&
                hasLabyrinthKeys &&
                eligibilityNote == null

    val isEncryptedEligible: Boolean
        get() =
            eligibilityStatus == CircleEligibilityStatus.Verified &&
                hasChatDevice &&
                hasLabyrinthKeys &&
                eligibilityNote == null
}

enum class CircleReportReason(
    val label: String,
    val atprotoReasonType: String,
) {
    Abuse("Harassment / Abuse", "com.atproto.moderation.defs#reasonRude"),
    Spam("Spam", "com.atproto.moderation.defs#reasonSpam"),
    Other("Other Violation", "com.atproto.moderation.defs#reasonOther"),
}

data class CirclePostItem(
    val uri: String,
    val post: FeedPost?,
    val unavailableReason: String?,
    val depth: Int = 0,
    val images: List<CircleImage> = emptyList(),
    val likeTarget: CircleLikeTarget? = null,
) {
    val canLike: Boolean get() = likeTarget != null
}

internal const val CIRCLE = "blue.catbird.circle"
internal const val ENCRYPTED_SPACE = "blue.catbird.circle.encrypted"
internal const val ENCRYPTED_POST = "blue.catbird.circle.post"
internal const val PUBLIC_POST = "app.bsky.feed.post"
internal const val CIRCLE_METADATA = "blue.catbird.circle.metadata"
internal const val CIRCLE_KEY = "blue.catbird.circle.key"
internal const val CIRCLE_CLIENT_ID = "https://circles.catbird.blue/oauth/client-metadata.json"
internal const val CIRCLE_PROTOCOL_REVISION = "1f510f8e36a973f6fd055da349b586918805ae66"
