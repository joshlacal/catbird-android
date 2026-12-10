package blue.catbird.feature.thread

import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.util.postFixtureUri
import blue.catbird.util.recordFixtureCid
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Server continuation (`moreReplies` / `moreParents`) and server threadgate/mute flags. */
class ThreadContinuationTest {
    private fun item(
        name: String,
        depth: Int,
        authorDid: String = "did:plc:user",
        moreReplies: Int = 0,
        moreParents: Boolean = false,
        hiddenByThreadgate: Boolean = false,
        mutedByViewer: Boolean = false,
    ): ThreadItemV2 {
        val uri = postFixtureUri(name)
        return ThreadItemV2(
            uri = uri,
            depth = depth,
            post =
                AppBskyFeedDefsPostView(
                    uri = ATProtocolURI(uri),
                    cid = CID(recordFixtureCid(uri)),
                    author =
                        AppBskyActorDefsProfileViewBasic(
                            did = DID.parse(authorDid),
                            handle = Handle("user.bsky.social"),
                            viewer = AppBskyActorDefsViewerState(),
                        ),
                    record = buildJsonObject {},
                    indexedAt = ATProtocolDate("2026-01-01T00:00:00Z"),
                    viewer = AppBskyFeedDefsViewerState(),
                ),
            moreReplies = moreReplies,
            moreParents = moreParents,
            hiddenByThreadgate = hiddenByThreadgate,
            mutedByViewer = mutedByViewer,
        )
    }

    private fun build(
        items: List<ThreadItemV2>,
        view: ThreadViewOption = ThreadViewOption.TREE,
        collapsed: Set<String> = emptySet(),
        threadgateHidden: Set<String> = effectiveThreadgateHidden(items, emptySet(), emptySet()),
        otherVisible: Boolean = false,
    ) = buildThreadDisplay(
        items = items,
        view = view,
        viewerDid = "did:plc:me",
        hiddenPostUris = emptySet(),
        threadgateHiddenReplies = threadgateHidden,
        otherItemsVisible = otherVisible,
        collapsedBranchUris = collapsed,
    )

    private fun keys(display: List<ThreadDisplayItem>) = display.map { it.key }

    @Test
    fun truncatedReply_emitsReadMoreAfterItsSubtree_withDepth() {
        val anchor = item("anchor", 0, authorDid = "did:plc:me")
        val r1 = item("r1", 1, moreReplies = 3)
        val r1a = item("r1a", 2, moreReplies = 2)
        val r2 = item("r2", 1)
        val display = build(listOf(anchor, r1, r1a, r2))

        val k = keys(display)
        val r1aIdx = k.indexOf(r1a.uri)
        val readMoreInner = k.indexOf("read_more_${r1a.uri}")
        val readMoreOuter = k.indexOf("read_more_${r1.uri}")
        val r2Idx = k.indexOf(r2.uri)
        // Innermost continuation first, both before the next sibling branch.
        assertTrue(r1aIdx < readMoreInner && readMoreInner < readMoreOuter && readMoreOuter < r2Idx)

        val outer = display[readMoreOuter] as ThreadDisplayItem.ReadMore
        assertEquals(r1.uri, outer.targetUri)
        assertEquals(3, outer.moreCount)
        assertEquals(1, outer.depth)
        assertEquals(2, (display[readMoreInner] as ThreadDisplayItem.ReadMore).depth)
    }

    @Test
    fun truncatedLastReply_flushesReadMoreAtEnd_linearToo() {
        val anchor = item("anchor", 0)
        val r1 = item("r1", 1)
        val r1a = item("r1a", 2, moreReplies = 5)
        val display = build(listOf(anchor, r1, r1a), view = ThreadViewOption.LINEAR)
        val last = display.last() as ThreadDisplayItem.ReadMore
        assertEquals(r1a.uri, last.targetUri)
        assertEquals(5, last.moreCount)
    }

    @Test
    fun collapsedBranch_suppressesNestedAndOwnReadMore() {
        val anchor = item("anchor", 0)
        val r1 = item("r1", 1, moreReplies = 4)
        val r1a = item("r1a", 2, moreReplies = 2)
        val display = build(listOf(anchor, r1, r1a), collapsed = setOf(r1.uri))
        assertTrue(display.none { it is ThreadDisplayItem.ReadMore })
    }

    @Test
    fun noTruncation_noContinuationRows() {
        val display = build(listOf(item("p", -1), item("anchor", 0), item("r1", 1)))
        assertTrue(display.none { it is ThreadDisplayItem.ReadMore || it is ThreadDisplayItem.ReadMoreUp })
    }

    @Test
    fun truncatedParentChain_emitsReadMoreUpFirst_targetingTopParent() {
        val top = item("p2", -2, moreParents = true)
        val p1 = item("p1", -1)
        val anchor = item("anchor", 0)
        val display = build(listOf(top, p1, anchor))
        val first = display.first() as ThreadDisplayItem.ReadMoreUp
        assertEquals(top.uri, first.targetUri)
        assertEquals(top.uri, display[1].key)
    }

    @Test
    fun serverHiddenByThreadgate_movesReplyAndSubtreeToOtherBucket() {
        val anchor = item("anchor", 0, authorDid = "did:plc:me")
        val hidden = item("hidden", 1, hiddenByThreadgate = true)
        val hiddenChild = item("hiddenChild", 2)
        val visible = item("visible", 1)
        val items = listOf(anchor, hidden, hiddenChild, visible)

        val collapsed = keys(build(items))
        assertFalse(hidden.uri in collapsed)
        assertFalse(hiddenChild.uri in collapsed)
        assertTrue(visible.uri in collapsed)
        assertTrue("show_other_replies" in collapsed)

        val expanded = keys(build(items, otherVisible = true))
        assertTrue("other_${hidden.uri}" in expanded)
        assertTrue("other_${hiddenChild.uri}" in expanded)
    }

    @Test
    fun serverMutedByViewer_bucketed_exceptAnchorAuthorAndViewer() {
        val anchor = item("anchor", 0, authorDid = "did:plc:op")
        val muted = item("muted", 1, mutedByViewer = true)
        val mutedOp = item("mutedOp", 1, authorDid = "did:plc:op", mutedByViewer = true)
        val mutedMe = item("mutedMe", 1, authorDid = "did:plc:me", mutedByViewer = true)
        val k = keys(build(listOf(anchor, muted, mutedOp, mutedMe)))
        assertFalse(muted.uri in k)
        assertTrue(mutedOp.uri in k)
        assertTrue(mutedMe.uri in k)
        assertTrue("show_other_replies" in k)
    }

    @Test
    fun hiddenReply_doesNotEmitInlineReadMore() {
        val anchor = item("anchor", 0)
        val hidden = item("hidden", 1, hiddenByThreadgate = true, moreReplies = 3)
        val display = build(listOf(anchor, hidden))
        assertTrue(display.none { it is ThreadDisplayItem.ReadMore })
    }

    @Test
    fun effectiveThreadgateHidden_mergesServerFlags_andHonorsLocalUnhide() {
        val a = item("a", 1, hiddenByThreadgate = true)
        val b = item("b", 1, hiddenByThreadgate = true)
        val c = item("c", 1)
        val result =
            effectiveThreadgateHidden(
                items = listOf(a, b, c),
                locallyHidden = setOf(c.uri),
                locallyUnhidden = setOf(b.uri),
            )
        assertEquals(setOf(a.uri, c.uri), result)
    }

    @Test
    fun locallyUnhiddenServerFlaggedReply_rendersInline() {
        val anchor = item("anchor", 0, authorDid = "did:plc:me")
        val reply = item("reply", 1, hiddenByThreadgate = true)
        val items = listOf(anchor, reply)
        val hidden = effectiveThreadgateHidden(items, emptySet(), setOf(reply.uri))
        assertTrue(reply.uri in keys(build(items, threadgateHidden = hidden)))
    }
}
