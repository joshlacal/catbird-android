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
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadBranchFoldingTest {

    private fun mockThreadItem(uriStr: String, depth: Int, isAnchor: Boolean = false): ThreadItemV2 {
        val post = AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uriStr),
            cid = CID(recordFixtureCid(uriStr)),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse("did:plc:author1"),
                handle = Handle("author.bsky.social"),
            ),
            record = buildJsonObject {},
            indexedAt = ATProtocolDate("2026-08-24T12:00:00Z"),
        )
        return ThreadItemV2(
            uri = uriStr,
            depth = depth,
            post = post,
            isAnchor = isAnchor,
        )
    }

    @Test
    fun `countDescendants accurately counts subtree size in flat list`() {
        val items = listOf(
            mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true),
            mockThreadItem(postFixtureUri("reply1"), depth = 1),
            mockThreadItem(postFixtureUri("reply1_1"), depth = 2),
            mockThreadItem(postFixtureUri("reply1_1_1"), depth = 3),
            mockThreadItem(postFixtureUri("reply1_2"), depth = 2),
            mockThreadItem(postFixtureUri("reply2"), depth = 1),
            mockThreadItem(postFixtureUri("reply2_1"), depth = 2),
        )

        // Replies sublist
        val replies = items.subList(1, items.size)
        // replies[0] is postFixtureUri("reply1") (depth 1) -> descendants are reply1_1, reply1_1_1, reply1_2 (3 items)
        assertEquals(3, ThreadTreeAlgorithms.countDescendants(replies, 0))

        // replies[1] is postFixtureUri("reply1_1") (depth 2) -> descendants are reply1_1_1 (1 item)
        assertEquals(1, ThreadTreeAlgorithms.countDescendants(replies, 1))

        // replies[2] is postFixtureUri("reply1_1_1") (depth 3) -> 0 descendants
        assertEquals(0, ThreadTreeAlgorithms.countDescendants(replies, 2))

        // replies[4] is postFixtureUri("reply2") (depth 1) -> descendants are reply2_1 (1 item)
        assertEquals(1, ThreadTreeAlgorithms.countDescendants(replies, 4))
    }

    @Test
    fun `buildThreadDisplay with TREE mode collapses branch and emits badge`() {
        val items = listOf(
            mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true),
            mockThreadItem(postFixtureUri("reply1"), depth = 1),
            mockThreadItem(postFixtureUri("reply1_1"), depth = 2),
            mockThreadItem(postFixtureUri("reply1_2"), depth = 2),
            mockThreadItem(postFixtureUri("reply2"), depth = 1),
        )

        val displayItems = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.TREE,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = setOf(postFixtureUri("reply1")),
        )

        // Expected items: Anchor, ReplyComposerPrompt, Post(at://reply1, isBranchCollapsed=true), CollapsedBranchBadge(at://reply1, count=2), Post(at://reply2)
        val postKeys = displayItems.map { it.key }
        assertTrue(postKeys.contains(postFixtureUri("anchor")))
        assertTrue(postKeys.contains(postFixtureUri("reply1")))
        assertTrue(postKeys.contains("collapsed_badge_${postFixtureUri("reply1")}"))
        assertTrue(postKeys.contains(postFixtureUri("reply2")))

        // Pruned items should NOT be present
        assertFalse(postKeys.contains(postFixtureUri("reply1_1")))
        assertFalse(postKeys.contains(postFixtureUri("reply1_2")))

        val collapsedPost = displayItems.filterIsInstance<ThreadDisplayItem.Post>().first { it.key == postFixtureUri("reply1") }
        assertTrue(collapsedPost.isBranchCollapsed)
        assertEquals(2, collapsedPost.collapsedRepliesCount)
        assertFalse(collapsedPost.showChildLine)

        val badge = displayItems.filterIsInstance<ThreadDisplayItem.CollapsedBranchBadge>().first()
        assertEquals(postFixtureUri("reply1"), badge.rootUri)
        assertEquals(2, badge.collapsedCount)
    }

    @Test
    fun `buildThreadDisplay with LINEAR mode ignores collapsed branches`() {
        val items = listOf(
            mockThreadItem(postFixtureUri("anchor"), depth = 0, isAnchor = true),
            mockThreadItem(postFixtureUri("reply1"), depth = 1),
            mockThreadItem(postFixtureUri("reply1_1"), depth = 2),
            mockThreadItem(postFixtureUri("reply2"), depth = 1),
        )

        val displayItems = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.LINEAR,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            collapsedBranchUris = setOf(postFixtureUri("reply1")),
        )

        val postKeys = displayItems.map { it.key }
        // In linear mode, all items must remain visible and no collapsed badge is emitted
        assertTrue(postKeys.contains(postFixtureUri("reply1")))
        assertTrue(postKeys.contains(postFixtureUri("reply1_1")))
        assertTrue(postKeys.contains(postFixtureUri("reply2")))
        assertFalse(postKeys.any { it.startsWith("collapsed_badge_") })
    }
}
