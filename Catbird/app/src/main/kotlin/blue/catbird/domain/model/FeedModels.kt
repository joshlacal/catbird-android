package blue.catbird.domain.model

import blue.catbird.data.bluemoji.BluemojiClaim
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.services.moderation.PostModeration

/*
 * Domain models for the feed/timeline system.
 *
 * These models decouple the UI layer from the Petrel-generated AT Protocol
 * types, making the feed easier to test and reason about.
 */

/** A single post in a feed, including interaction state. */
data class FeedPost(
    val uri: String,
    val cid: String,
    val author: FeedAuthor,
    val text: String,
    val indexedAt: String,
    val replyCount: Int,
    val repostCount: Int,
    val likeCount: Int,
    val quoteCount: Int,
    val isLiked: Boolean,
    val isReposted: Boolean,
    val isBookmarked: Boolean,
    val likeUri: String?,
    val repostUri: String?,
    val embed: FeedEmbed?,
    val labels: List<LabelValue> = emptyList(),
    val authorModeration: AuthorModerationState = AuthorModerationState(),
    val moderation: PostModeration? = null,
    val reason: FeedReason?,
    val reply: FeedReplyRef?,
    /**
     * Light copy of the immediate parent post, when this post appeared in the
     * feed as a reply and the parent was hydrated as a viewable post. Rendered as
     * thread context above this post (see [sliceKind]).
     */
    val parentPost: ThreadContextPost? = null,
    /**
     * Light copy of the thread root post, when distinct from [parentPost]. Rendered
     * at the top of a 3-stack thread slice.
     */
    val rootPost: ThreadContextPost? = null,
    /** How the feed row should render surrounding thread context. */
    val sliceKind: ThreadSliceKind = ThreadSliceKind.SINGLE,
    val moderationListUi: ModerationUi? = null,
    val moderationMediaUi: ModerationUi? = null,
    val threadMuted: Boolean = false,
    val feedContext: String? = null,
    val reqId: String? = null,
    val isOrphan: Boolean = false,
    val isParentBlocked: Boolean = false,
    val isParentNotFound: Boolean = false,
    val langs: List<String> = emptyList(),
    val isPinned: Boolean = false,
    val viewerReplyDisabled: Boolean = false,
    val viewerEmbeddingDisabled: Boolean = false,
    val authorBlockedForViewer: Boolean = false,
    /** AT Protocol rich-text facets from the record (UTF-8 byte offsets); empty when none. */
    val facets: List<RichTextFacet> = emptyList(),
    val createdAt: String? = null,
    val recordTags: List<String> = emptyList(),
    /** Thread parents retain media descriptions even when the preview omits the media. */
    val contextAltTexts: List<String> = emptyList(),
)

/**
 * A lightweight copy of a post shown as thread context (parent/root) above a
 * feed reply. Carries only what the stacked context rows need to render.
 */
data class ThreadContextPost(
    val uri: String,
    val cid: String,
    val author: FeedAuthor,
    val text: String,
    val indexedAt: String,
    val facets: List<RichTextFacet> = emptyList(),
    val viewerReplyDisabled: Boolean = false,
    val viewerEmbeddingDisabled: Boolean = false,
    val moderation: FeedModerationMetadata = FeedModerationMetadata(),
)

/**
 * How a feed row renders the reply thread it belongs to. Mirrors the iOS
 * feed-tuner slices (see Catbird `FeedTuner.createSlice`).
 */
enum class ThreadSliceKind {
    /** Standalone post — no reply context, or a repost/pin (reason present). */
    SINGLE,

    /** parent → reply. The parent is also the thread root (root == parent). */
    PARENT_REPLY,

    /** root → parent → reply, contiguous (parent's parent IS the root). */
    ROOT_PARENT_REPLY,

    /**
     * root → "⋯ View full thread" → parent → reply. There is a gap between the
     * root and the parent (parent's parent is NOT the root), so intermediate
     * posts are elided behind the "View full thread" affordance.
     */
    ROOT_TRUNCATED_PARENT_REPLY,
}

/** Author information for a post. */
data class FeedAuthor(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val following: Boolean = false,
    val verification: VerificationState? = null,
    val status: LiveStatus? = null,
)

/** Reference to the parent/root of a reply, including URIs for thread grouping. */
data class FeedReplyRef(
    val parentAuthor: FeedAuthor?,
    val rootAuthor: FeedAuthor?,
    val parentUri: String? = null,
    val rootUri: String? = null,
)

/** Why a post appeared in the feed (repost, pin). */
sealed class FeedReason {
    data class Repost(
        val by: FeedAuthor,
        val indexedAt: String,
    ) : FeedReason()

    data object Pin : FeedReason()
}

// ---------------------------------------------------------------------------
// Embed types
// ---------------------------------------------------------------------------

/** Sealed hierarchy for post embeds. */
sealed class FeedEmbed {
    data class Sticker(
        val name: String,
        val claim: BluemojiClaim?,
    ) : FeedEmbed()

    data class Images(
        val images: List<FeedImage>,
    ) : FeedEmbed()

    data class External(
        val link: ExternalLink,
    ) : FeedEmbed()

    data class LinkedRecord(
        val label: String,
        val title: String,
        val url: String,
        val media: FeedEmbed? = null,
    ) : FeedEmbed()

    data class Record(
        val post: QuotePost,
    ) : FeedEmbed()

    data class RecordWithMedia(
        val post: QuotePost,
        val media: FeedEmbed,
    ) : FeedEmbed()

    data class Video(
        val thumbnail: String?,
        val playlist: String,
        val alt: String?,
        val aspectRatio: Pair<Int, Int>? = null,
        val isGifPresentation: Boolean = false,
    ) : FeedEmbed()

    data class Unknown(
        val type: String,
    ) : FeedEmbed()
}

data class FeedImage(
    val thumb: String,
    val fullsize: String,
    val alt: String,
    val aspectRatio: Pair<Int, Int>?,
)

data class ExternalLink(
    val uri: String,
    val title: String,
    val description: String,
    val thumb: String?,
)

data class QuotePost(
    val uri: String,
    val cid: String,
    val author: FeedAuthor,
    val text: String,
    val indexedAt: String,
    val embed: FeedEmbed?,
    val isNotFound: Boolean = false,
    val isBlocked: Boolean = false,
    val isDetached: Boolean = false,
    val facets: List<RichTextFacet> = emptyList(),
)

// ---------------------------------------------------------------------------
// Feed state
// ---------------------------------------------------------------------------

/** Represents the current state of a feed data fetch. */
sealed class FeedState {
    data object Loading : FeedState()

    data class Success(
        val posts: List<FeedPost>,
        val cursor: String?,
        val hasMore: Boolean,
    ) : FeedState()

    data class Error(
        val message: String,
    ) : FeedState()
}

// ---------------------------------------------------------------------------
// Saved feeds (feed picker)
// ---------------------------------------------------------------------------

/** A single saved feed entry from the user's preferences. */
data class SavedFeed(
    val id: String,
    val type: String,
    val value: String,
    val pinned: Boolean,
    val displayName: String? = null,
    val avatarUrl: String? = null,
)
