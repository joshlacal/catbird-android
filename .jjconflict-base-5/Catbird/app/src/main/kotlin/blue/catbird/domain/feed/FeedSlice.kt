package blue.catbird.domain.feed

import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.FeedReason

data class FeedSlice(
    val key: String, // "slice-<uri>-<indexedAt>"
    val items: List<FeedPost>, // 1..3: [root?, parent?, post]
    val rootUri: String,
    val isIncompleteThread: Boolean,
    val isFallbackMarker: Boolean = false,
    val reason: FeedReason? = null,
    val feedContext: String? = null,
    val reqId: String? = null,
) {
    val post: FeedPost get() = items.last()
    val isReply: Boolean get() = items.size > 1 || post.reply != null
    val isRepost: Boolean get() = reason is FeedReason.Repost
    fun authors(): List<String> = items.map { it.author.did }
}
