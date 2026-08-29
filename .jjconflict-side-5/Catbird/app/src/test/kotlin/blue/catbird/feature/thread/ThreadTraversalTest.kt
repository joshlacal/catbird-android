package blue.catbird.feature.thread

import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import kotlinx.serialization.json.buildJsonObject
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadTraversalTest {

    private fun makeItem(
        uri: String,
        depth: Int,
        authorDid: String = "did:plc:user",
        isMuted: Boolean = false,
        isBlocked: Boolean = false,
        isNotFound: Boolean = false,
    ) = ThreadItemV2(
        uri = uri,
        depth = depth,
        post = if (isBlocked || isNotFound) null else AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID("c1"),
            author = AppBskyActorDefsProfileViewBasic(
                did = DID.parse(authorDid),
                handle = Handle("user.bsky.social"),
                viewer = AppBskyActorDefsViewerState(muted = isMuted)
            ),
            record = buildJsonObject {},
            indexedAt = ATProtocolDate("2026-01-01T00:00:00Z"),
            viewer = AppBskyFeedDefsViewerState()
        ),
        isBlocked = isBlocked,
        isNotFound = isNotFound,
    )

    @Test
    fun threadgateHiddenReply_movesToOtherBucketWithSubtree() {
        val anchor = makeItem("at://anchor", depth = 0, authorDid = "did:plc:me")
        val r1 = makeItem("at://r1", depth = 1)
        val r1a = makeItem("at://r1a", depth = 2)
        val r2 = makeItem("at://r2", depth = 1)

        val items = listOf(anchor, r1, r1a, r2)
        val display = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.LINEAR,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = setOf("at://r1"),
            moderationVerdicts = emptyMap(),
            otherItemsVisible = false,
            hasServerOtherReplies = false,
            serverOtherItems = emptyList()
        )

        val postUris = display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri }
        assertEquals(listOf("at://anchor", "at://r2"), postUris)
        assertTrue(display.any { it is ThreadDisplayItem.ShowOtherReplies })
    }

    @Test
    fun mutedAuthorReply_movesToOtherBucketUnlessViewer() {
        val anchor = makeItem("at://anchor", depth = 0, authorDid = "did:plc:root")
        val mutedReply = makeItem("at://muted_reply", depth = 1, authorDid = "did:plc:muted", isMuted = true)
        val normalReply = makeItem("at://normal_reply", depth = 1, authorDid = "did:plc:friend")

        val items = listOf(anchor, mutedReply, normalReply)
        val display = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.LINEAR,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet(),
            moderationVerdicts = emptyMap(),
            otherItemsVisible = false,
            hasServerOtherReplies = false,
            serverOtherItems = emptyList()
        )

        val postUris = display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri }
        assertEquals(listOf("at://anchor", "at://normal_reply"), postUris)
        assertTrue(display.any { it is ThreadDisplayItem.ShowOtherReplies })
    }

    @Test
    fun blockedItem_rendersTombstone() {
        val blockedParent = makeItem("at://blocked_parent", depth = -1, isBlocked = true)
        val anchor = makeItem("at://anchor", depth = 0)

        val items = listOf(blockedParent, anchor)
        val display = buildThreadDisplay(
            items = items,
            view = ThreadViewOption.LINEAR,
            viewerDid = "did:plc:me",
            hiddenPostUris = emptySet(),
            threadgateHiddenReplies = emptySet()
        )

        assertTrue(display.any { it is ThreadDisplayItem.Tombstone && it.kind == TombstoneKind.BLOCKED })
    }
}
