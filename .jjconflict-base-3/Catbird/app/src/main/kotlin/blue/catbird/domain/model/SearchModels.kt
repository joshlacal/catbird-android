package blue.catbird.domain.model

/**
 * Generic container for paginated search results.
 */
data class SearchResults<T>(
    val items: List<T>,
    val cursor: String?,
    val hasMore: Boolean,
)

/**
 * A feed generator (custom feed) returned by suggested-feeds or search.
 */
data class FeedGenerator(
    val uri: String,
    val cid: String,
    val did: String,
    val creator: ProfileView,
    val displayName: String,
    val description: String?,
    val avatarUrl: String?,
    val likeCount: Int,
    val isOnline: Boolean,
    val isValid: Boolean,
)
