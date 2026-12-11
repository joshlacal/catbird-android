package blue.catbird.domain.feed

import blue.catbird.ui.components.PostCardData

sealed interface FeedRow {
    val key: String

    data class Slice(
        val slice: FeedSlice,
        val indexInSlice: Int,
        val showReplyTo: Boolean,
        override val key: String,
        val cardData: PostCardData? = null,
    ) : FeedRow

    data class CollapsedByFilter(
        val sliceKey: String,
        val rule: SmartFilterRule,
    ) : FeedRow {
        override val key: String = "smart-filter-${rule.id}-$sliceKey"
    }

    data object AllFiltered : FeedRow {
        override val key: String = "smart-filters-empty"
    }

    data class ViewFullThread(
        val uri: String,
        override val key: String,
    ) : FeedRow

    data class FallbackMarker(
        override val key: String = "row-fallback-marker",
    ) : FeedRow

    data class ShowLessFollowup(
        val uri: String,
        override val key: String,
    ) : FeedRow

    data class LoadMoreError(
        override val key: String = "row-load-more-error",
    ) : FeedRow

    data class ShutdownNotice(
        val feedUri: String,
        override val key: String,
    ) : FeedRow

    /** Seam only. This area emits the empty slot at the F5 slice indices; 13-shell renders the content. */
    data class InterstitialSlot(
        val sliceIndex: Int,
        val kind: InterstitialKind,
        override val key: String,
    ) : FeedRow
}

/** Slot identities this area reserves; 13-shell owns every renderer + the ProgressGuide state behind them. */
enum class InterstitialKind {
    PROGRESS_GUIDE,
    COMPOSER_PROMPT,
    TRENDING_TOPICS,
    SUGGESTED_FOLLOWS,
    TRENDING_VIDEOS,
    AGE_ASSURANCE,
}
