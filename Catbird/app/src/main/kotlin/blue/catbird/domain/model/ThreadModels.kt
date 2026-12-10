package blue.catbird.domain.model

import blue.catbird.petrel.generated.AppBskyFeedDefsPostView

/**
 * A single post within a flattened thread tree.
 *
 * @param post The underlying Bluesky post data.
 * @param depth Nesting depth (0 = root-level, 1+ = reply depth).
 * @param isHighlighted Whether this is the "main" post the user navigated to.
 */
data class ThreadPost(
    val post: AppBskyFeedDefsPostView,
    val depth: Int,
    val isHighlighted: Boolean = false,
)

/**
 * A fully flattened thread tree ready for display.
 *
 * @param ancestors Parent chain leading up to [main], ordered root-first.
 * @param main The focal post the user tapped on.
 * @param replies Flattened reply tree below [main], ordered depth-first.
 */
data class ThreadTree(
    val ancestors: List<ThreadPost>,
    val main: ThreadPost,
    val replies: List<ThreadPost>,
)

/**
 * UI state for the thread screen.
 */
sealed interface ThreadState {
    data object Loading : ThreadState

    data class Success(
        val thread: ThreadTree,
    ) : ThreadState

    data class Error(
        val message: String,
    ) : ThreadState

    data object NotFound : ThreadState
}

/**
 * Paginated list of users who liked a post.
 */
data class LikesList(
    val users: List<LikeUser>,
    val cursor: String?,
)

data class LikeUser(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val indexedAt: String,
)

/**
 * Paginated list of users who reposted a post.
 */
data class RepostsList(
    val users: List<RepostUser>,
    val cursor: String?,
)

data class RepostUser(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

/**
 * Paginated list of posts that quote a given post.
 */
data class QuotesList(
    val posts: List<AppBskyFeedDefsPostView>,
    val cursor: String?,
)

// ---------------------------------------------------------------------------
// V2 Thread models (flat list from getPostThreadV2 / getPostThreadOtherV2)
// ---------------------------------------------------------------------------

/**
 * A single item from the V2 flat thread response.
 */
data class ThreadItemV2(
    val uri: String,
    val depth: Int,
    val post: AppBskyFeedDefsPostView?,
    val isBlocked: Boolean = false,
    val isNotFound: Boolean = false,
    val isNoUnauthenticated: Boolean = false,
    val isAnchor: Boolean = false,
    val mutedByViewer: Boolean = false,
    val hiddenByThreadgate: Boolean = false,
    /** Best-effort count of replies the server did not include (depth/branching budget). */
    val moreReplies: Int = 0,
    /** True when the server cut off ancestors above this item. */
    val moreParents: Boolean = false,
)

/**
 * Result of getPostThreadV2 — a flat list plus metadata.
 */
data class ThreadV2(
    val items: List<ThreadItemV2>,
    val hasOtherReplies: Boolean,
)
