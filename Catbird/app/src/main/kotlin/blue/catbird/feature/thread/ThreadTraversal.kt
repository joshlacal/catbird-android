package blue.catbird.feature.thread

import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.services.notifications.AutomatedFunnelLabelPolicy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

enum class ThreadSortOption(
    val wire: String,
    val queryValue: String,
) {
    HOTNESS("hotness", "top"),
    OLDEST("oldest", "oldest"),
    NEWEST("newest", "newest"),
    MOST_LIKES("most-likes", "top"),
    RANDOM("random", "top"),
    ;

    companion object {
        fun fromWire(v: String?): ThreadSortOption = entries.firstOrNull { it.wire == v } ?: HOTNESS
    }
}

enum class ThreadViewOption { LINEAR, TREE }

enum class TombstoneKind { BLOCKED, NOT_FOUND, DELETED, NO_UNAUTHENTICATED }

/**
 * Tree node representation for thread hierarchical operations.
 */
data class ThreadNode(
    val item: ThreadItemV2,
    val children: List<ThreadNode> = emptyList(),
    val isCollapsed: Boolean = false,
) {
    val uri: String get() = item.uri
    val depth: Int get() = item.depth

    /**
     * Recursively counts all descendants in this subtree.
     */
    fun totalDescendants(): Int = children.size + children.sumOf { it.totalDescendants() }
}

/**
 * Utility algorithms for flat-list tree traversal and subtree slicing.
 */
object ThreadTreeAlgorithms {
    /**
     * Counts all descendants of the item at [startIndex] in a depth-first flattened list.
     */
    fun countDescendants(
        items: List<ThreadItemV2>,
        startIndex: Int,
    ): Int {
        if (startIndex !in items.indices) return 0
        val rootDepth = items[startIndex].depth
        var count = 0
        for (i in (startIndex + 1)..items.lastIndex) {
            if (items[i].depth > rootDepth) {
                count++
            } else {
                break
            }
        }
        return count
    }

    /**
     * Converts a flat depth-first list of thread items into a tree of [ThreadNode]s.
     */
    fun buildTree(items: List<ThreadItemV2>): List<ThreadNode> {
        if (items.isEmpty()) return emptyList()

        val rootNodes = mutableListOf<ThreadNode>()
        val stack = ArrayDeque<Pair<ThreadItemV2, MutableList<ThreadNode>>>()

        for (item in items) {
            val childrenList = mutableListOf<ThreadNode>()
            while (stack.isNotEmpty() && stack.last().first.depth >= item.depth) {
                val (poppedItem, poppedChildren) = stack.removeLast()
                val node = ThreadNode(item = poppedItem, children = poppedChildren)
                if (stack.isNotEmpty()) {
                    stack.last().second.add(node)
                } else {
                    rootNodes.add(node)
                }
            }
            stack.addLast(item to childrenList)
        }

        while (stack.isNotEmpty()) {
            val (poppedItem, poppedChildren) = stack.removeLast()
            val node = ThreadNode(item = poppedItem, children = poppedChildren)
            if (stack.isNotEmpty()) {
                stack.last().second.add(node)
            } else {
                rootNodes.add(node)
            }
        }

        return rootNodes
    }
}

sealed interface ThreadDisplayItem {
    val key: String

    data class Post(
        override val key: String,
        val item: ThreadItemV2,
        val isAnchor: Boolean,
        val depth: Int,
        val showChildLine: Boolean,
        val isBranchCollapsed: Boolean = false,
        val collapsedRepliesCount: Int = 0,
        val hasChildren: Boolean = false,
    ) : ThreadDisplayItem

    data class CollapsedBranchBadge(
        override val key: String,
        val rootUri: String,
        val collapsedCount: Int,
        val depth: Int,
    ) : ThreadDisplayItem

    data class Tombstone(
        override val key: String,
        val kind: TombstoneKind,
    ) : ThreadDisplayItem

    data class ReadMore(
        override val key: String,
        val targetUri: String,
        val moreCount: Int,
        /** Depth of the post whose replies were truncated; drives tree-view indentation. */
        val depth: Int = 0,
    ) : ThreadDisplayItem

    data class ReadMoreUp(
        override val key: String,
        val targetUri: String,
    ) : ThreadDisplayItem

    data class CollapsedCycle(
        override val key: String,
        val collapsedCount: Int,
    ) : ThreadDisplayItem

    data class ShowOtherReplies(
        override val key: String,
    ) : ThreadDisplayItem

    data class AutomatedFunnelDisclosure(
        override val key: String,
        val hiddenCount: Int,
        val isExpanded: Boolean,
    ) : ThreadDisplayItem

    data class ReplyComposerPrompt(
        override val key: String,
    ) : ThreadDisplayItem
}

/**
 * Configuration for sinking `automated-funnel` replies in [buildThreadDisplay].
 */
data class ThreadAutomatedFunnelOptions(
    val moderationPrefs: ModerationPrefs? = null,
    val expanded: Boolean = false,
    val authorFollowedOverrides: Map<String, Boolean> = emptyMap(),
    val now: Instant = Instant.now(),
)

/**
 * Threadgate-hidden reply URIs for a thread: the server's `hiddenByThreadgate` flags plus this
 * session's local hides, minus replies the root author un-hid this session (the server flag
 * stays stale until the thread reloads).
 */
fun effectiveThreadgateHidden(
    items: List<ThreadItemV2>,
    locallyHidden: Set<String>,
    locallyUnhidden: Set<String>,
): Set<String> {
    val serverHidden =
        items
            .asSequence()
            .filter { it.hiddenByThreadgate }
            .map { it.uri }
            .toSet()
    return (serverHidden - locallyUnhidden) + locallyHidden
}

private data class ParentChainAnalysis(
    val parents: List<ThreadItemV2>,
    val collapsedCycleCount: Int,
) {
    val hasCollapsedCycle: Boolean get() = collapsedCycleCount > 0
}

private fun recordReplyUris(item: ThreadItemV2): Pair<String?, String?> {
    val reply = (item.post?.record as? JsonObject)?.get("reply") as? JsonObject
    val parentUri = ((reply?.get("parent") as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
    val rootUri = ((reply?.get("root") as? JsonObject)?.get("uri") as? JsonPrimitive)?.contentOrNull
    return parentUri to rootUri
}

private fun isSelfReferential(item: ThreadItemV2): Boolean {
    val (parentUri, rootUri) = recordReplyUris(item)
    return parentUri == item.uri || rootUri == item.uri
}

private fun hasAnchorCycle(
    rawParents: List<ThreadItemV2>,
    anchor: ThreadItemV2?,
): Boolean = anchor != null && (isSelfReferential(anchor) || rawParents.any { it.uri == anchor.uri })

private fun detectParentStepCycle(
    candidate: ThreadItemV2,
    anchorUri: String?,
    keptReversed: MutableList<ThreadItemV2>,
    keptIndexByUri: Map<String, Int>,
    totalRawParents: Int,
): ParentChainAnalysis? {
    val existingIdx = keptIndexByUri[candidate.uri]
    val (parentUri, _) = recordReplyUris(candidate)
    val targetIdx = parentUri?.let(keptIndexByUri::get)
    return when {
        isSelfReferential(candidate) ->
            ParentChainAnalysis(
                parents = keptReversed.asReversed(),
                collapsedCycleCount = maxOf(1, totalRawParents - keptReversed.size),
            )
        existingIdx != null -> {
            keptReversed.subList(existingIdx, keptReversed.size).clear()
            ParentChainAnalysis(
                parents = keptReversed.asReversed(),
                collapsedCycleCount = maxOf(1, totalRawParents - keptReversed.size),
            )
        }
        parentUri != null && parentUri == anchorUri ->
            ParentChainAnalysis(parents = emptyList(), collapsedCycleCount = totalRawParents)
        targetIdx != null -> {
            keptReversed.subList(targetIdx, keptReversed.size).clear()
            ParentChainAnalysis(
                parents = keptReversed.asReversed(),
                collapsedCycleCount = maxOf(1, totalRawParents - keptReversed.size),
            )
        }
        else -> null
    }
}

private fun analyzeParentChain(
    rawParents: List<ThreadItemV2>,
    anchor: ThreadItemV2?,
): ParentChainAnalysis {
    if (hasAnchorCycle(rawParents, anchor)) {
        return ParentChainAnalysis(parents = emptyList(), collapsedCycleCount = maxOf(1, rawParents.size))
    }

    val keptReversed = mutableListOf<ThreadItemV2>()
    val keptIndexByUri = HashMap<String, Int>(rawParents.size)
    var cycleResult: ParentChainAnalysis? = null

    for (idx in rawParents.lastIndex downTo 0) {
        val candidate = rawParents[idx]
        cycleResult =
            detectParentStepCycle(
                candidate = candidate,
                anchorUri = anchor?.uri,
                keptReversed = keptReversed,
                keptIndexByUri = keptIndexByUri,
                totalRawParents = rawParents.size,
            )
        if (cycleResult != null) break
        keptIndexByUri[candidate.uri] = keptReversed.size
        keptReversed.add(candidate)
    }

    return cycleResult ?: ParentChainAnalysis(parents = keptReversed.asReversed(), collapsedCycleCount = 0)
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
    collapsedBranchUris: Set<String> = emptySet(),
    automatedFunnel: ThreadAutomatedFunnelOptions = ThreadAutomatedFunnelOptions(),
): List<ThreadDisplayItem> {
    if (items.isEmpty()) return emptyList()

    val result = mutableListOf<ThreadDisplayItem>()

    // Find anchor index FIRST so repeated parent copies of the anchor never clobber it.
    val anchorIdx =
        items
            .indexOfFirst { it.depth == 0 || it.isAnchor }
            .takeIf { it >= 0 } ?: 0

    val rawParents = if (anchorIdx > 0) items.subList(0, anchorIdx) else emptyList()
    val anchor = items.getOrNull(anchorIdx)
    val rawRepliesSlice = if (anchorIdx < items.lastIndex) items.subList(anchorIdx + 1, items.size) else emptyList()

    val parentAnalysis = analyzeParentChain(rawParents = rawParents, anchor = anchor)
    val parents = parentAnalysis.parents

    // Seed seen URIs with anchor and all parent URIs (including collapsed cyclic parents)
    // so cyclic or repeated nodes can never produce duplicate LazyColumn keys.
    val seenUris = HashSet<String>(items.size + serverOtherItems.size)
    if (anchor != null) seenUris.add(anchor.uri)
    rawParents.forEach { seenUris.add(it.uri) }

    val rawReplies = rawRepliesSlice.filter { seenUris.add(it.uri) }
    val uniqueServerOtherItems = serverOtherItems.filter { seenUris.add(it.uri) }

    if (parentAnalysis.hasCollapsedCycle) {
        // Collapse cyclic/self-referential parent chains into a single clean notice and suppress ReadMoreUp.
        result.add(
            ThreadDisplayItem.CollapsedCycle(
                key = "collapsed_cycle_${anchor?.uri ?: "root"}",
                collapsedCount = parentAnalysis.collapsedCycleCount,
            ),
        )
    } else {
        // The server cut ancestors above the topmost returned item: offer to re-anchor there.
        val topItem = parents.firstOrNull() ?: anchor ?: items.first()
        if (topItem.moreParents && topItem.post != null) {
            result.add(ThreadDisplayItem.ReadMoreUp("read_more_up_${topItem.uri}", topItem.uri))
        }
    }

    // Parents
    if (parents.isNotEmpty()) {
        parents.forEachIndexed { _, parentItem ->
            when {
                parentItem.isBlocked -> result.add(ThreadDisplayItem.Tombstone("parent_blocked_${parentItem.uri}", TombstoneKind.BLOCKED))
                parentItem.isNotFound ->
                    result.add(
                        ThreadDisplayItem.Tombstone("parent_notfound_${parentItem.uri}", TombstoneKind.NOT_FOUND),
                    )
                parentItem.isNoUnauthenticated ->
                    result.add(
                        ThreadDisplayItem.Tombstone("parent_nounauth_${parentItem.uri}", TombstoneKind.NO_UNAUTHENTICATED),
                    )
                else ->
                    result.add(
                        ThreadDisplayItem.Post(
                            key = parentItem.uri,
                            item = parentItem,
                            isAnchor = false,
                            depth = parentItem.depth,
                            showChildLine = true,
                        ),
                    )
            }
        }
    }

    // Anchor
    if (anchor != null) {
        when {
            anchor.isBlocked -> result.add(ThreadDisplayItem.Tombstone("anchor_blocked_${anchor.uri}", TombstoneKind.BLOCKED))
            anchor.isNotFound -> result.add(ThreadDisplayItem.Tombstone("anchor_notfound_${anchor.uri}", TombstoneKind.NOT_FOUND))
            anchor.isNoUnauthenticated ->
                result.add(
                    ThreadDisplayItem.Tombstone("anchor_nounauth_${anchor.uri}", TombstoneKind.NO_UNAUTHENTICATED),
                )
            else -> {
                result.add(
                    ThreadDisplayItem.Post(
                        key = anchor.uri,
                        item = anchor.copy(isAnchor = true),
                        isAnchor = true,
                        depth = 0,
                        showChildLine = false,
                    ),
                )
                if (anchor.post?.viewer?.replyDisabled != true) {
                    result.add(ThreadDisplayItem.ReplyComposerPrompt("reply_prompt_${anchor.uri}"))
                }
            }
        }
    }

    // Replies bucketing
    val anchorAuthorDid =
        anchor
            ?.post
            ?.author
            ?.did
            ?.toString()
    val buckets =
        partitionReplies(
            rawReplies = rawReplies,
            viewerDid = viewerDid,
            anchorAuthorDid = anchorAuthorDid,
            hiddenPostUris = hiddenPostUris,
            threadgateHiddenReplies = threadgateHiddenReplies,
            moderationVerdicts = moderationVerdicts,
            automatedFunnel = automatedFunnel,
        )

    // Render main replies with branch folding
    appendMainReplies(result, buckets.mainReplies, view, collapsedBranchUris)

    // Sunk automated-funnel replies behind collapsible disclosure row
    if (buckets.sunkFunnelReplies.isNotEmpty()) {
        result.add(
            ThreadDisplayItem.AutomatedFunnelDisclosure(
                key = "automated_funnel_disclosure_${anchor?.uri ?: "root"}",
                hiddenCount = buckets.sunkFunnelReplies.size,
                isExpanded = automatedFunnel.expanded,
            ),
        )
        if (automatedFunnel.expanded) {
            appendMainReplies(
                result = result,
                mainReplies = buckets.sunkFunnelReplies,
                view = view,
                collapsedBranchUris = collapsedBranchUris,
                keyPrefix = "funnel_",
            )
        }
    }

    // Other items / Show Other Replies
    val allOtherItems = buckets.otherReplies + uniqueServerOtherItems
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
                        showChildLine = false,
                    ),
                )
            }
        }
    }

    return result
}

private data class ReplyBuckets(
    val mainReplies: List<ThreadItemV2>,
    val sunkFunnelReplies: List<ThreadItemV2>,
    val otherReplies: List<ThreadItemV2>,
)

private fun partitionReplies(
    rawReplies: List<ThreadItemV2>,
    viewerDid: String?,
    anchorAuthorDid: String?,
    hiddenPostUris: Set<String>,
    threadgateHiddenReplies: Set<String>,
    moderationVerdicts: Map<String, Boolean>,
    automatedFunnel: ThreadAutomatedFunnelOptions,
): ReplyBuckets {
    val mainReplies = mutableListOf<ThreadItemV2>()
    val sunkFunnelReplies = mutableListOf<ThreadItemV2>()
    val otherReplies = mutableListOf<ThreadItemV2>()

    var otherSubtreeRootDepth: Int? = null
    var funnelSubtreeRootDepth: Int? = null

    for (reply in rawReplies) {
        if (otherSubtreeRootDepth != null && reply.depth <= otherSubtreeRootDepth) {
            otherSubtreeRootDepth = null
        }
        if (funnelSubtreeRootDepth != null && reply.depth <= funnelSubtreeRootDepth) {
            funnelSubtreeRootDepth = null
        }

        val replyAuthorDid =
            reply.post
                ?.author
                ?.did
                ?.toString()
        when {
            otherSubtreeRootDepth != null -> otherReplies.add(reply)
            shouldBucketReplyAsOther(
                reply = reply,
                replyAuthorDid = replyAuthorDid,
                viewerDid = viewerDid,
                anchorAuthorDid = anchorAuthorDid,
                hiddenPostUris = hiddenPostUris,
                threadgateHiddenReplies = threadgateHiddenReplies,
                moderationVerdicts = moderationVerdicts,
            ) -> {
                otherSubtreeRootDepth = reply.depth
                otherReplies.add(reply)
            }
            funnelSubtreeRootDepth != null -> sunkFunnelReplies.add(reply)
            shouldBucketReplyAsFunnel(reply, replyAuthorDid, viewerDid, automatedFunnel) -> {
                funnelSubtreeRootDepth = reply.depth
                sunkFunnelReplies.add(reply)
            }
            else -> mainReplies.add(reply)
        }
    }

    return ReplyBuckets(
        mainReplies = mainReplies,
        sunkFunnelReplies = sunkFunnelReplies,
        otherReplies = otherReplies,
    )
}

private fun shouldBucketReplyAsOther(
    reply: ThreadItemV2,
    replyAuthorDid: String?,
    viewerDid: String?,
    anchorAuthorDid: String?,
    hiddenPostUris: Set<String>,
    threadgateHiddenReplies: Set<String>,
    moderationVerdicts: Map<String, Boolean>,
): Boolean {
    val isMutedAuthor =
        reply.post
            ?.author
            ?.viewer
            ?.muted == true ||
            reply.mutedByViewer
    val isMuted = isMutedAuthor && replyAuthorDid != viewerDid && replyAuthorDid != anchorAuthorDid
    return isMuted ||
        reply.uri in threadgateHiddenReplies ||
        reply.uri in hiddenPostUris ||
        moderationVerdicts[reply.uri] == true
}

private fun shouldBucketReplyAsFunnel(
    reply: ThreadItemV2,
    replyAuthorDid: String?,
    viewerDid: String?,
    automatedFunnel: ThreadAutomatedFunnelOptions,
): Boolean {
    val followedOverride = replyAuthorDid?.let { automatedFunnel.authorFollowedOverrides[it] }
    return AutomatedFunnelLabelPolicy.shouldSinkThreadReply(
        post = reply.post,
        viewerDid = viewerDid,
        isAuthorFollowedOverride = followedOverride,
        moderationPrefs = automatedFunnel.moderationPrefs,
        now = automatedFunnel.now,
    )
}

/**
 * Appends display items for the main (non-"other") replies with branch folding.
 *
 * Linear in [mainReplies]: `hasChildren` is a next-item depth check, and descendants are
 * counted only for collapsed branches, whose subtree is then skipped.
 *
 * A reply the server truncated (`moreReplies > 0`) gets a [ThreadDisplayItem.ReadMore] row
 * after its rendered subtree, so the reader can re-anchor on it and continue. Collapsed
 * branches never emit one (their subtree, including nested continuations, is folded).
 */
internal fun appendMainReplies(
    result: MutableList<ThreadDisplayItem>,
    mainReplies: List<ThreadItemV2>,
    view: ThreadViewOption,
    collapsedBranchUris: Set<String>,
    keyPrefix: String = "",
) {
    // Continuations wait until their post's subtree ends (innermost first).
    val pendingReadMore = ArrayDeque<ThreadItemV2>()

    fun flushReadMore(untilDepth: Int) {
        while (pendingReadMore.isNotEmpty() && pendingReadMore.last().depth >= untilDepth) {
            val owner = pendingReadMore.removeLast()
            result.add(
                ThreadDisplayItem.ReadMore(
                    key = "${keyPrefix}read_more_${owner.uri}",
                    targetUri = owner.uri,
                    moreCount = owner.moreReplies,
                    depth = owner.depth,
                ),
            )
        }
    }

    var i = 0
    while (i < mainReplies.size) {
        val replyItem = mainReplies[i]
        flushReadMore(replyItem.depth)
        // O(1): in a depth-first list, a node has descendants iff the next item is deeper.
        // Equivalent to countDescendants(mainReplies, i) > 0 without scanning the subtree.
        val hasChildren = i < mainReplies.lastIndex && mainReplies[i + 1].depth > replyItem.depth
        val isCollapsed = (view == ThreadViewOption.TREE) && (replyItem.uri in collapsedBranchUris) && hasChildren

        if (isCollapsed) {
            // Only collapsed branches need the exact count; the scan is skipped past below,
            // so each reply is visited by at most one descendant scan (O(n) overall).
            val descendantCount = ThreadTreeAlgorithms.countDescendants(mainReplies, i)
            // Render the collapsed parent post
            when {
                replyItem.isBlocked ->
                    result.add(
                        ThreadDisplayItem.Tombstone("${keyPrefix}reply_blocked_${replyItem.uri}", TombstoneKind.BLOCKED),
                    )
                replyItem.isNotFound ->
                    result.add(
                        ThreadDisplayItem.Tombstone("${keyPrefix}reply_notfound_${replyItem.uri}", TombstoneKind.NOT_FOUND),
                    )
                replyItem.isNoUnauthenticated ->
                    result.add(
                        ThreadDisplayItem.Tombstone("${keyPrefix}reply_nounauth_${replyItem.uri}", TombstoneKind.NO_UNAUTHENTICATED),
                    )
                else -> {
                    result.add(
                        ThreadDisplayItem.Post(
                            key = "$keyPrefix${replyItem.uri}",
                            item = replyItem,
                            isAnchor = false,
                            depth = replyItem.depth,
                            showChildLine = false,
                            isBranchCollapsed = true,
                            collapsedRepliesCount = descendantCount,
                            hasChildren = true,
                        ),
                    )
                    // Render compact collapsed badge directly below
                    result.add(
                        ThreadDisplayItem.CollapsedBranchBadge(
                            key = "${keyPrefix}collapsed_badge_${replyItem.uri}",
                            rootUri = replyItem.uri,
                            collapsedCount = descendantCount,
                            depth = replyItem.depth,
                        ),
                    )
                }
            }
            // Skip all folded descendants
            i += (descendantCount + 1)
        } else {
            // Expanded / Normal node
            val showLine =
                if (view == ThreadViewOption.TREE) {
                    hasChildren
                } else {
                    i < mainReplies.lastIndex && mainReplies[i + 1].depth >= replyItem.depth
                }

            when {
                replyItem.isBlocked ->
                    result.add(
                        ThreadDisplayItem.Tombstone("${keyPrefix}reply_blocked_${replyItem.uri}", TombstoneKind.BLOCKED),
                    )
                replyItem.isNotFound ->
                    result.add(
                        ThreadDisplayItem.Tombstone("${keyPrefix}reply_notfound_${replyItem.uri}", TombstoneKind.NOT_FOUND),
                    )
                replyItem.isNoUnauthenticated ->
                    result.add(
                        ThreadDisplayItem.Tombstone("${keyPrefix}reply_nounauth_${replyItem.uri}", TombstoneKind.NO_UNAUTHENTICATED),
                    )
                else ->
                    result.add(
                        ThreadDisplayItem.Post(
                            key = "$keyPrefix${replyItem.uri}",
                            item = replyItem,
                            isAnchor = false,
                            depth = replyItem.depth,
                            showChildLine = showLine,
                            isBranchCollapsed = false,
                            collapsedRepliesCount = 0,
                            hasChildren = hasChildren,
                        ),
                    )
            }
            if (replyItem.moreReplies > 0 && replyItem.post != null) {
                pendingReadMore.addLast(replyItem)
            }
            i++
        }
    }
    flushReadMore(Int.MIN_VALUE)
}
