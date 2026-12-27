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

/**
 * Lightweight profile returned by typeahead (basic fields only).
 */
data class TypeaheadProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val verification: VerificationState? = null,
)

data class StarterPackItem(
    val uri: String,
    val cid: String,
    val name: String,
    val description: String?,
    val creatorHandle: String,
    val creatorDisplayName: String?,
    val sampleAvatarUrls: List<String>,
    val joinedCount: Int,
)

data class TrendingTopic(
    val topic: String,
    val displayName: String,
    val link: String,
    val description: String?,
    val postCount: Int,
    val category: String?,
    val status: String?,
    val actorAvatarUrls: List<String>,
)

data class PostSearchPage(
    val posts: List<FeedPost>,
    val cursor: String?,
    val hasMore: Boolean,
    val detectedQueryLanguages: List<String>,
)
