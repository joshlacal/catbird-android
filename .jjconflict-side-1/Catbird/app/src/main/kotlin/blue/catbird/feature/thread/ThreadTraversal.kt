package blue.catbird.feature.thread

import blue.catbird.domain.model.ThreadItemV2

enum class ThreadSortOption(val wire: String, val queryValue: String) {
    HOTNESS("hotness", "top"),
    OLDEST("oldest", "oldest"),
    NEWEST("newest", "newest"),
    MOST_LIKES("most-likes", "top"),
    RANDOM("random", "top");

    companion object {
        fun fromWire(v: String?): ThreadSortOption = entries.firstOrNull { it.wire == v } ?: HOTNESS
    }
}

enum class ThreadViewOption { LINEAR, TREE }

enum class TombstoneKind { BLOCKED, NOT_FOUND, DELETED, NO_UNAUTHENTICATED }

sealed interface ThreadDisplayItem {
    val key: String

    data class Post(
        override val key: String,
        val item: ThreadItemV2,
        val isAnchor: Boolean,
        val depth: Int,
        val showChildLine: Boolean,
    ) : ThreadDisplayItem

    data class Tombstone(
        override val key: String,
        val kind: TombstoneKind
    ) : ThreadDisplayItem

    data class ReadMore(
        override val key: String,
        val targetUri: String,
        val moreCount: Int
    ) : ThreadDisplayItem

    data class ReadMoreUp(
        override val key: String,
        val targetUri: String
    ) : ThreadDisplayItem

    data class ShowOtherReplies(
        override val key: String
    ) : ThreadDisplayItem

    data class ReplyComposerPrompt(
        override val key: String
    ) : ThreadDisplayItem
}

fun buildThreadDisplay(
    items: List<ThreadItemV2>,
    view: ThreadViewOption,
    viewerDid: String?,
    hiddenPostUris: Set<String>,
    threadgateHiddenReplies: Set<String>,
    moderationVerdicts: Map<String, Boolean> = emptyMap(),
    otherItemsVisible: Boolean = false,
    hasServerOtherReplies: Boolean = false,
    serverOtherItems: List<ThreadItemV2> = emptyList(),
): List<ThreadDisplayItem> {
    if (items.isEmpty()) return emptyList()

    val result = mutableListOf<ThreadDisplayItem>()

    // Find anchor index
    val anchorIdx = items.indexOfFirst { it.depth == 0 || it.isAnchor }
        .takeIf { it >= 0 } ?: 0

    val parents = if (anchorIdx > 0) items.subList(0, anchorIdx) else emptyList()
    val anchor = items.getOrNull(anchorIdx)
    val rawReplies = if (anchorIdx < items.lastIndex) items.subList(anchorIdx + 1, items.size) else emptyList()

    // Parents
    if (parents.isNotEmpty()) {
        parents.forEachIndexed { _, parentItem ->
            when {
                parentItem.isBlocked -> result.add(ThreadDisplayItem.Tombstone("parent_blocked_${parentItem.uri}", TombstoneKind.BLOCKED))
                parentItem.isNotFound -> result.add(ThreadDisplayItem.Tombstone("parent_notfound_${parentItem.uri}", TombstoneKind.NOT_FOUND))
                parentItem.isNoUnauthenticated -> result.add(ThreadDisplayItem.Tombstone("parent_nounauth_${parentItem.uri}", TombstoneKind.NO_UNAUTHENTICATED))
                else -> result.add(
                    ThreadDisplayItem.Post(
                        key = parentItem.uri,
                        item = parentItem,
                        isAnchor = false,
                        depth = parentItem.depth,
                        showChildLine = true
                    )
                )
            }
        }
    }

    // Anchor
    if (anchor != null) {
        when {
            anchor.isBlocked -> result.add(ThreadDisplayItem.Tombstone("anchor_blocked_${anchor.uri}", TombstoneKind.BLOCKED))
            anchor.isNotFound -> result.add(ThreadDisplayItem.Tombstone("anchor_notfound_${anchor.uri}", TombstoneKind.NOT_FOUND))
            anchor.isNoUnauthenticated -> result.add(ThreadDisplayItem.Tombstone("anchor_nounauth_${anchor.uri}", TombstoneKind.NO_UNAUTHENTICATED))
            else -> {
                result.add(
                    ThreadDisplayItem.Post(
                        key = anchor.uri,
                        item = anchor.copy(isAnchor = true),
                        isAnchor = true,
                        depth = 0,
                        showChildLine = false
                    )
                )
                if (anchor.post?.viewer?.replyDisabled != true) {
                    result.add(ThreadDisplayItem.ReplyComposerPrompt("reply_prompt_${anchor.uri}"))
                }
            }
        }
    }

    // Replies bucketing
    val anchorAuthorDid = anchor?.post?.author?.did?.toString()
    val mainReplies = mutableListOf<ThreadItemV2>()
    val otherReplies = mutableListOf<ThreadItemV2>()

    var inOtherSubtree = false
    var otherSubtreeRootDepth = 0

    for (reply in rawReplies) {
        val replyAuthorDid = reply.post?.author?.did?.toString()
        val isMuted = reply.post?.author?.viewer?.muted == true && replyAuthorDid != viewerDid && replyAuthorDid != anchorAuthorDid
        val isThreadgateHidden = reply.uri in threadgateHiddenReplies
        val isHiddenForMe = reply.uri in hiddenPostUris
        val isModerationFiltered = moderationVerdicts[reply.uri] == true

        val shouldBeInOther = isMuted || isThreadgateHidden || isHiddenForMe || isModerationFiltered

        if (inOtherSubtree) {
            if (reply.depth > otherSubtreeRootDepth) {
                otherReplies.add(reply)
                continue
            } else {
                inOtherSubtree = false
            }
        }

        if (shouldBeInOther) {
            inOtherSubtree = true
            otherSubtreeRootDepth = reply.depth
            otherReplies.add(reply)
        } else {
            mainReplies.add(reply)
        }
    }

    // Render main replies
    if (view == ThreadViewOption.TREE) {
        mainReplies.forEachIndexed { index, replyItem ->
            val hasChild = index < mainReplies.lastIndex && mainReplies[index + 1].depth > replyItem.depth
            when {
                replyItem.isBlocked -> result.add(ThreadDisplayItem.Tombstone("reply_blocked_${replyItem.uri}", TombstoneKind.BLOCKED))
                replyItem.isNotFound -> result.add(ThreadDisplayItem.Tombstone("reply_notfound_${replyItem.uri}", TombstoneKind.NOT_FOUND))
                replyItem.isNoUnauthenticated -> result.add(ThreadDisplayItem.Tombstone("reply_nounauth_${replyItem.uri}", TombstoneKind.NO_UNAUTHENTICATED))
                else -> result.add(
                    ThreadDisplayItem.Post(
                        key = replyItem.uri,
                        item = replyItem,
                        isAnchor = false,
                        depth = replyItem.depth,
                        showChildLine = hasChild
                    )
                )
            }
        }
    } else {
        // LINEAR view
        mainReplies.forEachIndexed { index, replyItem ->
            val showLine = index < mainReplies.lastIndex && mainReplies[index + 1].depth >= replyItem.depth
            when {
                replyItem.isBlocked -> result.add(ThreadDisplayItem.Tombstone("reply_blocked_${replyItem.uri}", TombstoneKind.BLOCKED))
                replyItem.isNotFound -> result.add(ThreadDisplayItem.Tombstone("reply_notfound_${replyItem.uri}", TombstoneKind.NOT_FOUND))
                replyItem.isNoUnauthenticated -> result.add(ThreadDisplayItem.Tombstone("reply_nounauth_${replyItem.uri}", TombstoneKind.NO_UNAUTHENTICATED))
                else -> result.add(
                    ThreadDisplayItem.Post(
                        key = replyItem.uri,
                        item = replyItem,
                        isAnchor = false,
                        depth = replyItem.depth,
                        showChildLine = showLine
                    )
                )
            }
        }
    }

    // Other items / Show Other Replies
    val allOtherItems = otherReplies + serverOtherItems
    if (allOtherItems.isNotEmpty() || hasServerOtherReplies) {
        if (!otherItemsVisible) {
            result.add(ThreadDisplayItem.ShowOtherReplies("show_other_replies"))
        } else {
            allOtherItems.forEach { otherItem ->
                result.add(
                    ThreadDisplayItem.Post(
                        key = "other_${otherItem.uri}",
                        item = otherItem,
                        isAnchor = false,
                        depth = otherItem.depth,
                        showChildLine = false
                    )
                )
            }
        }
    }

    return result
}
