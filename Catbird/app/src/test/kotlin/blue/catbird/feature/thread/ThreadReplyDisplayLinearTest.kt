package blue.catbird.feature.thread

import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.util.postFixtureUri
import blue.catbird.util.recordFixtureCid
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Stitch insight 53db780b: reply display construction must be linear, with output identical
 * to the previous builder (kept below as [oracleAppendMainReplies]).
 */
class ThreadReplyDisplayLinearTest {
    private val sharedPost =
        AppBskyFeedDefsPostView(
            uri = ATProtocolURI(postFixtureUri("shared")),
            cid = CID(recordFixtureCid(postFixtureUri("shared"))),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse("did:plc:author1"),
                    handle = Handle("author.bsky.social"),
                ),
            record = buildJsonObject {},
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
        )

    private fun item(
        name: String,
        depth: Int,
        blocked: Boolean = false,
        notFound: Boolean = false,
    ) = ThreadItemV2(
        uri = postFixtureUri(name),
        depth = depth,
        post = if (blocked || notFound) null else sharedPost,
        isBlocked = blocked,
        isNotFound = notFound,
    )

    /** The pre-fix builder loop, verbatim except for the extraction into a function. */
    private fun oracleAppendMainReplies(
        result: MutableList<ThreadDisplayItem>,
        mainReplies: List<ThreadItemV2>,
        view: ThreadViewOption,
        collapsedBranchUris: Set<String>,
    ) {
        var i = 0
        while (i < mainReplies.size) {
            val replyItem = mainReplies[i]
            val descendantCount = ThreadTreeAlgorithms.countDescendants(mainReplies, i)
            val hasChildren = descendantCount > 0
            val isCollapsed = (view == ThreadViewOption.TREE) && (replyItem.uri in collapsedBranchUris) && hasChildren
            if (isCollapsed) {
                when {
                    replyItem.isBlocked -> result.add(ThreadDisplayItem.Tombstone("reply_blocked_${replyItem.uri}", TombstoneKind.BLOCKED))
                    replyItem.isNotFound ->
                        result.add(
                            ThreadDisplayItem.Tombstone("reply_notfound_${replyItem.uri}", TombstoneKind.NOT_FOUND),
                        )
                    replyItem.isNoUnauthenticated ->
                        result.add(
                            ThreadDisplayItem.Tombstone("reply_nounauth_${replyItem.uri}", TombstoneKind.NO_UNAUTHENTICATED),
                        )
                    else -> {
                        result.add(
                            ThreadDisplayItem.Post(
                                key = replyItem.uri,
                                item = replyItem,
                                isAnchor = false,
                                depth = replyItem.depth,
                                showChildLine = false,
                                isBranchCollapsed = true,
                                collapsedRepliesCount = descendantCount,
                                hasChildren = true,
                            ),
                        )
                        result.add(
                            ThreadDisplayItem.CollapsedBranchBadge(
                                key = "collapsed_badge_${replyItem.uri}",
                                rootUri = replyItem.uri,
                                collapsedCount = descendantCount,
                                depth = replyItem.depth,
                            ),
                        )
                    }
                }
                i += (descendantCount + 1)
            } else {
                val showLine =
                    if (view == ThreadViewOption.TREE) {
                        hasChildren
                    } else {
                        i < mainReplies.lastIndex && mainReplies[i + 1].depth >= replyItem.depth
                    }
                when {
                    replyItem.isBlocked -> result.add(ThreadDisplayItem.Tombstone("reply_blocked_${replyItem.uri}", TombstoneKind.BLOCKED))
                    replyItem.isNotFound ->
                        result.add(
                            ThreadDisplayItem.Tombstone("reply_notfound_${replyItem.uri}", TombstoneKind.NOT_FOUND),
                        )
                    replyItem.isNoUnauthenticated ->
                        result.add(
                            ThreadDisplayItem.Tombstone("reply_nounauth_${replyItem.uri}", TombstoneKind.NO_UNAUTHENTICATED),
                        )
                    else ->
                        result.add(
                            ThreadDisplayItem.Post(
                                key = replyItem.uri,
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
                i++
            }
        }
    }

    private fun chain(n: Int) = (1..n).map { item("chain_$it", it) }

    /** Random valid depth-first tree: each depth is in 1..(previous depth + 1). */
    private fun randomTree(
        n: Int,
        seed: Int,
    ): List<ThreadItemV2> {
        val rnd = Random(seed)
        var prev = 0
        return (0 until n).map { idx ->
            val depth = rnd.nextInt(1, prev + 2)
            prev = depth
            when (rnd.nextInt(12)) {
                0 -> item("r${seed}_$idx", depth, blocked = true)
                1 -> item("r${seed}_$idx", depth, notFound = true)
                else -> item("r${seed}_$idx", depth)
            }
        }
    }

    private fun assertParity(
        replies: List<ThreadItemV2>,
        collapsed: Set<String>,
    ) {
        for (view in ThreadViewOption.entries) {
            val expected = mutableListOf<ThreadDisplayItem>()
            oracleAppendMainReplies(expected, replies, view, collapsed)
            val actual = mutableListOf<ThreadDisplayItem>()
            appendMainReplies(actual, replies, view, collapsed)
            assertEquals("view=$view collapsed=${collapsed.size}", expected, actual)
        }
    }

    @Test
    fun `output matches previous builder on fixed and random fixtures`() {
        val wide = listOf(item("w1", 1), item("w2", 1), item("w2a", 2), item("w3", 1), item("w3a", 2), item("w3b", 2))
        val nested =
            listOf(
                item("n1", 1),
                item("n2", 2),
                item("n3", 3),
                item("n4", 2),
                item("n5", 1),
                item("n6", 2, blocked = true),
                item("n7", 3),
                item("n8", 1, notFound = true),
            )
        val fixtures =
            listOf(emptyList(), chain(1), chain(40), wide, nested) +
                (1..25).map { randomTree(200, it) }

        for (replies in fixtures) {
            assertParity(replies, emptySet())
            assertParity(replies, replies.map { it.uri }.toSet()) // everything collapsed, incl. leaves
            val rnd = Random(replies.size)
            assertParity(replies, replies.filter { rnd.nextInt(4) == 0 }.map { it.uri }.toSet())
        }
    }

    @Test
    fun `end to end buildThreadDisplay keeps collapsed badge counts`() {
        val items =
            listOf(ThreadItemV2(uri = postFixtureUri("anchor"), depth = 0, post = sharedPost, isAnchor = true)) +
                chain(50)
        val display =
            buildThreadDisplay(
                items = items,
                view = ThreadViewOption.TREE,
                viewerDid = null,
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
                collapsedBranchUris = setOf(postFixtureUri("chain_10")),
            )
        val badge = display.filterIsInstance<ThreadDisplayItem.CollapsedBranchBadge>().single()
        assertEquals(40, badge.collapsedCount)
    }

    /** Counts element reads so the complexity assertion is deterministic, not wall-clock based. */
    private class CountingList(
        private val backing: List<ThreadItemV2>,
    ) : AbstractList<ThreadItemV2>() {
        var reads = 0L
        override val size: Int get() = backing.size

        override fun get(index: Int): ThreadItemV2 {
            reads++
            return backing[index]
        }
    }

    @Test
    fun `5000 reply chain is built with a linear number of reads`() {
        val n = 5_000
        val replies = chain(n)
        for (view in ThreadViewOption.entries) {
            val counting = CountingList(replies)
            appendMainReplies(mutableListOf(), counting, view, emptySet())
            assertTrue("view=$view reads=${counting.reads}", counting.reads <= 4L * n)

            // Positive control: the previous builder is quadratic on the same input.
            val oracleCounting = CountingList(replies)
            oracleAppendMainReplies(mutableListOf(), oracleCounting, view, emptySet())
            assertTrue("oracle reads=${oracleCounting.reads}", oracleCounting.reads > 1_000L * n)
        }
    }

    @Test
    fun `collapsed branches are scanned once each`() {
        val n = 5_000
        // 50 top-level branches of 100 descendants each, every branch collapsed.
        val replies =
            (0 until 50).flatMap { b ->
                listOf(item("b$b", 1)) + (1..99).map { item("b${b}_$it", 2) }
            }
        val counting = CountingList(replies)
        val out = mutableListOf<ThreadDisplayItem>()
        appendMainReplies(out, counting, ThreadViewOption.TREE, (0 until 50).map { postFixtureUri("b$it") }.toSet())
        assertEquals(100, out.size) // 50 posts + 50 badges
        assertTrue("reads=${counting.reads}", counting.reads <= 4L * n)
    }
}
