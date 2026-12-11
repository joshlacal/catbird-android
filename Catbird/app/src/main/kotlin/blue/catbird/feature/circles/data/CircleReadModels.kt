package blue.catbird.feature.circles.data

import blue.catbird.domain.model.FeedPost

enum class CircleAvailability { Available, Unsupported, Disabled, AccessRequired }

class CircleAccessRequiredException internal constructor() : Exception("This account does not have access to this Circle.")

data class CirclePage<T>(
    val items: List<T>,
    val cursor: String?,
)

data class CircleInfo(
    val space: String,
    val name: String,
    val encrypted: Boolean,
)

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
