package blue.catbird.feature.thread

import blue.catbird.util.postFixtureUri
import blue.catbird.util.recordFixtureCid
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadTraversalStressTest {

    private fun mockThreadItem(
        uriStr: String,
        depth: Int,
        isAnchor: Boolean = false,
        isBlocked: Boolean = false,
        isNotFound: Boolean = false,
    ): ThreadItemV2 {
        val post = if (!isBlocked && !isNotFound) {
            AppBskyFeedDefsPostView(
                uri = ATProtocolURI(uriStr),
                cid = CID(recordFixtureCid(uriStr)),
                author = AppBskyActorDefsProfileViewBasic(
                    did = DID.parse("did:plc:author1"),
                    handle = Handle("author.bsky.social"),
                ),
                record = buildJsonObject {},
                indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
            )
        } else null

        return ThreadItemV2(
            uri = uriStr,
            depth = depth,
            post = post,
            isAnchor = isAnchor,
            isBlocked = isBlocked,
            isNotFound = isNotFound,
        )
    }

    @Test
    fun `stress test deep nested tree with depth 100`() {
        val depthCount = 100
        val items = mutableListOf<ThreadItemV2>()
        items.add(mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true))

        for (d in 1..depthCount) {
            items.add(mockThreadItem(postFixtureUri("post_depth_$d"), depth = d))
        }

        val replies = items.subList(1, items.size)
        // For each node at depth d, descendants should be (depthCount - d)
        for (d in 1..depthCount) {
            val idx = d - 1
            val expectedDescendants = depthCount - d
            val actual = ThreadTreeAlgorithms.countDescendants(replies, idx)
            assertEquals("Descendants mismatch at depth $d", expectedDescendants, actual)
        }

        // Test buildTree on 100-level deep chain
        val tree = ThreadTreeAlgorithms.buildTree(replies)
        assertEquals(1, tree.size)
        var currentNode: ThreadNode? = tree[0]
        for (d in 1..depthCount) {
            assertNotNull(currentNode)
            assertEquals(postFixtureUri("post_depth_$d"), currentNode!!.uri)
            assertEquals(depthCount - d, currentNode.totalDescendants())
            currentNode = currentNode.children.firstOrNull()
        }

        // Test collapsing node at depth 50
        val collapsedUri = postFixtureUri("post_depth_50")
        val displayItems = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.TREE,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = setOf(collapsedUri),
        )

        // Depth 1 to 50 should be present
        for (d in 1..50) {
            assertTrue("Depth $d should be present", displayItems.any { it.key == postFixtureUri("post_depth_$d") })
        }
        // Depth 51 to 100 should be pruned
        for (d in 51..depthCount) {
            assertFalse("Depth $d should be pruned", displayItems.any { it.key == postFixtureUri("post_depth_$d") })
        }

        // Verify badge
        val badge = displayItems.filterIsInstance<ThreadDisplayItem.CollapsedBranchBadge>().firstOrNull()
        assertNotNull(badge)
        assertEquals(collapsedUri, badge!!.rootUri)
        assertEquals(50, badge.collapsedCount) // 100 - 50 = 50 descendants
    }

    @Test
    fun `stress test wide branching tree with 10 branches and 210 total nodes`() {
        val items = mutableListOf<ThreadItemV2>()
        items.add(mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true))

        // 10 top-level replies (depth 1)
        // Each has 4 sub-replies (depth 2)
        // Each sub-reply has 3 sub-sub-replies (depth 3)
        // Total replies per branch = 1 + 4 + (4 * 3) = 1 + 4 + 12 = 17
        // Total replies = 10 * 17 = 170
        val branchCount = 10
        val subCount = 4
        val leafCount = 3

        for (b in 1..branchCount) {
            val branchUri = postFixtureUri("branch_$b")
            items.add(mockThreadItem(branchUri, depth = 1))
            for (s in 1..subCount) {
                val subUri = postFixtureUri("branch_${b}_sub_$s")
                items.add(mockThreadItem(subUri, depth = 2))
                for (l in 1..leafCount) {
                    val leafUri = postFixtureUri("branch_${b}_sub_${s}_leaf_$l")
                    items.add(mockThreadItem(leafUri, depth = 3))
                }
            }
        }

        val replies = items.subList(1, items.size)
        val tree = ThreadTreeAlgorithms.buildTree(replies)
        assertEquals(branchCount, tree.size)

        for (b in 0 until branchCount) {
            val root = tree[b]
            assertEquals(16, root.totalDescendants()) // 4 + 12
            assertEquals(subCount, root.children.size)
            for (sub in root.children) {
                assertEquals(leafCount, sub.totalDescendants())
                assertEquals(leafCount, sub.children.size)
            }
        }

        // Collapse branch 2 and branch 5
        val collapsedSet = setOf(postFixtureUri("branch_2"), postFixtureUri("branch_5"))
        val displayItems = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.TREE,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = collapsedSet,
        )

        // Branch 2 sub-items should be absent
        assertFalse(displayItems.any { it.key.startsWith(postFixtureUri("branch_2_sub_")) })
        // Branch 5 sub-items should be absent
        assertFalse(displayItems.any { it.key.startsWith(postFixtureUri("branch_5_sub_")) })

        // Branch 1, 3, 4, 6..10 sub-items should all be present
        for (b in listOf(1, 3, 4, 6, 7, 8, 9, 10)) {
            assertTrue(displayItems.any { it.key == postFixtureUri("branch_${b}_sub_1") })
            assertTrue(displayItems.any { it.key == postFixtureUri("branch_${b}_sub_1_leaf_1") })
        }

        val badges = displayItems.filterIsInstance<ThreadDisplayItem.CollapsedBranchBadge>()
        assertEquals(2, badges.size)
        assertEquals(setOf(postFixtureUri("branch_2"), postFixtureUri("branch_5")), badges.map { it.rootUri }.toSet())
        badges.forEach { assertEquals(16, it.collapsedCount) }
    }

    @Test
    fun `nested collapse and leaf collapse edge cases`() {
        val items = listOf(
            mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true),
            mockThreadItem(postFixtureUri("r1"), depth = 1),
            mockThreadItem(postFixtureUri("r1_1"), depth = 2),
            mockThreadItem(postFixtureUri("r1_1_1"), depth = 3),
            mockThreadItem(postFixtureUri("r2"), depth = 1),
        )

        // Case A: Collapsing a leaf node (at://r1_1_1) should be a NO-OP (no badge, node visible)
        val displayLeaf = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.TREE,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = setOf(postFixtureUri("r1_1_1")),
        )
        assertTrue(displayLeaf.any { it.key == postFixtureUri("r1_1_1") })
        assertFalse(displayLeaf.any { it is ThreadDisplayItem.CollapsedBranchBadge })

        // Case B: Ancestor (at://r1) and descendant (at://r1_1) both in collapsed set
        val displayNested = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.TREE,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = setOf(postFixtureUri("r1"), postFixtureUri("r1_1")),
        )
        // Only one badge for r1 with total count 2
        val badges = displayNested.filterIsInstance<ThreadDisplayItem.CollapsedBranchBadge>()
        assertEquals(1, badges.size)
        assertEquals(postFixtureUri("r1"), badges[0].rootUri)
        assertEquals(2, badges[0].collapsedCount)
        assertFalse(displayNested.any { it.key == postFixtureUri("r1_1") })
        assertFalse(displayNested.any { it.key == postFixtureUri("r1_1_1") })
        assertTrue(displayNested.any { it.key == postFixtureUri("r2") })
    }

    @Test
    fun `tombstone node folding behaviour`() {
        val items = listOf(
            mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true),
            mockThreadItem(postFixtureUri("blocked_root"), depth = 1, isBlocked = true),
            mockThreadItem(postFixtureUri("child1"), depth = 2),
            mockThreadItem(postFixtureUri("child2"), depth = 2),
            mockThreadItem(postFixtureUri("normal_root"), depth = 1),
        )

        val display = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.TREE,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = setOf(postFixtureUri("blocked_root")),
        )

        // Blocked root tombstone is emitted
        assertTrue(display.any { it.key == "reply_blocked_${postFixtureUri("blocked_root")}" })
        // Children should be pruned
        assertFalse(display.any { it.key == postFixtureUri("child1") })
        assertFalse(display.any { it.key == postFixtureUri("child2") })
        // Normal root is still rendered
        assertTrue(display.any { it.key == postFixtureUri("normal_root") })
    }
}
