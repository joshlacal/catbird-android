package blue.catbird.feature.thread

import blue.catbird.data.repository.ThreadRepositoryImpl
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsThreadViewPost
import blue.catbird.petrel.generated.AppBskyFeedDefsThreadViewPostParentUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsThreadViewPostRepliesUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.util.postFixtureUri
import blue.catbird.util.recordFixtureCid
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadCycleGuardTest {
    private fun makePostView(
        uri: String,
        parentUri: String? = null,
        rootUri: String? = null,
        authorDid: String = "did:plc:cycle",
    ): AppBskyFeedDefsPostView {
        val record =
            buildJsonObject {
                put("text", "Post $uri")
                if (parentUri != null) {
                    putJsonObject("reply") {
                        putJsonObject("parent") { put("uri", parentUri) }
                        putJsonObject("root") { put("uri", rootUri ?: parentUri) }
                    }
                }
            }
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI(uri),
            cid = CID(recordFixtureCid(uri)),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse(authorDid),
                    handle = Handle("cycle.bsky.social"),
                ),
            record = record,
            indexedAt = ATProtocolDate("2026-12-12T00:00:00Z"),
            viewer = AppBskyFeedDefsViewerState(),
        )
    }

    private fun makeItem(
        name: String,
        depth: Int,
        parentName: String? = null,
        rootName: String? = null,
        moreParents: Boolean = false,
    ): ThreadItemV2 {
        val uri = postFixtureUri(name)
        return ThreadItemV2(
            uri = uri,
            depth = depth,
            post =
                makePostView(
                    uri = uri,
                    parentUri = parentName?.let { postFixtureUri(it) },
                    rootUri = rootName?.let { postFixtureUri(it) },
                ),
            moreParents = moreParents,
        )
    }

    @Test
    fun flattenThread_terminatesOnSelfParentAndCyclicReplies() {
        val uriA = postFixtureUri("a")
        val uriB = postFixtureUri("b")
        val uriC = postFixtureUri("c")

        val postA = makePostView(uriA, parentUri = uriA, rootUri = uriA)
        val postB = makePostView(uriB)
        val postC = makePostView(uriC)

        val repeatA = AppBskyFeedDefsThreadViewPost(post = postA, parent = null, replies = null)
        val parentB =
            AppBskyFeedDefsThreadViewPost(
                post = postB,
                parent = AppBskyFeedDefsThreadViewPostParentUnion.ThreadViewPost(repeatA),
                replies = null,
            )

        val replyLoopA = AppBskyFeedDefsThreadViewPost(post = postA, parent = null, replies = null)
        val replyDuplicateC = AppBskyFeedDefsThreadViewPost(post = postC, parent = null, replies = null)
        val replyC =
            AppBskyFeedDefsThreadViewPost(
                post = postC,
                parent = null,
                replies =
                    listOf(
                        AppBskyFeedDefsThreadViewPostRepliesUnion.ThreadViewPost(replyLoopA),
                        AppBskyFeedDefsThreadViewPostRepliesUnion.ThreadViewPost(replyDuplicateC),
                    ),
            )

        val root =
            AppBskyFeedDefsThreadViewPost(
                post = postA,
                parent = AppBskyFeedDefsThreadViewPostParentUnion.ThreadViewPost(parentB),
                replies = listOf(AppBskyFeedDefsThreadViewPostRepliesUnion.ThreadViewPost(replyC)),
            )

        val tree = ThreadRepositoryImpl.flattenThread(root)
        assertEquals(listOf(uriB), tree.ancestors.map { it.post.uri.value })
        assertEquals(uriA, tree.main.post.uri.value)
        assertEquals(listOf(uriC), tree.replies.map { it.post.uri.value })
    }

    @Test
    fun buildThreadDisplay_collapsesRepeatedSelfUriParentsAndPreservesAnchor() {
        val items =
            listOf(
                makeItem("spam", depth = -2, parentName = "spam", moreParents = true),
                makeItem("spam", depth = -1, parentName = "spam"),
                makeItem("spam", depth = 0, parentName = "spam"),
            )

        val display =
            buildThreadDisplay(
                items = items,
                view = ThreadViewOption.LINEAR,
                viewerDid = "did:plc:me",
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
            )

        assertFalse(display.any { it is ThreadDisplayItem.ReadMoreUp })
        val collapsed = display.filterIsInstance<ThreadDisplayItem.CollapsedCycle>()
        assertEquals(1, collapsed.size)
        assertEquals(2, collapsed.first().collapsedCount)

        val posts = display.filterIsInstance<ThreadDisplayItem.Post>()
        assertEquals(1, posts.size)
        assertTrue(posts.first().isAnchor)
        assertEquals(postFixtureUri("spam"), posts.first().item.uri)
        // Keys must be unique so Jetpack Compose LazyColumn never throws
        assertEquals(display.size, display.map { it.key }.toSet().size)
    }

    @Test
    fun buildThreadDisplay_collapsesTwoNodeParentCycleAndSuppressesReadMoreUp() {
        val items =
            listOf(
                makeItem("b", depth = -2, parentName = "a", moreParents = true),
                makeItem("a", depth = -1, parentName = "b"),
                makeItem("anchor", depth = 0, parentName = "a"),
            )

        val display =
            buildThreadDisplay(
                items = items,
                view = ThreadViewOption.TREE,
                viewerDid = "did:plc:me",
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
            )

        assertFalse(display.any { it is ThreadDisplayItem.ReadMoreUp })
        val collapsed = display.filterIsInstance<ThreadDisplayItem.CollapsedCycle>()
        assertEquals(1, collapsed.size)
        assertEquals(2, collapsed.first().collapsedCount)
        assertEquals(listOf(postFixtureUri("anchor")), display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri })
    }

    @Test
    fun buildThreadDisplay_preservesCleanParentBelowSelfUriRoot() {
        val items =
            listOf(
                makeItem("spam", depth = -2, parentName = "spam", moreParents = true),
                makeItem("clean", depth = -1, parentName = "spam"),
                makeItem("anchor", depth = 0, parentName = "clean"),
            )

        val display =
            buildThreadDisplay(
                items = items,
                view = ThreadViewOption.LINEAR,
                viewerDid = "did:plc:me",
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
            )

        assertFalse(display.any { it is ThreadDisplayItem.ReadMoreUp })
        assertEquals(1, display.filterIsInstance<ThreadDisplayItem.CollapsedCycle>().size)
        assertEquals(
            listOf(postFixtureUri("clean"), postFixtureUri("anchor")),
            display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
    }

    @Test
    fun buildThreadDisplay_validLinearParentChainIsUnaffected() {
        val items =
            listOf(
                makeItem("root", depth = -2, parentName = null, moreParents = true),
                makeItem("parent", depth = -1, parentName = "root"),
                makeItem("anchor", depth = 0, parentName = "parent"),
            )

        val display =
            buildThreadDisplay(
                items = items,
                view = ThreadViewOption.LINEAR,
                viewerDid = "did:plc:me",
                hiddenPostUris = emptySet(),
                threadgateHiddenReplies = emptySet(),
            )

        assertTrue(display.any { it is ThreadDisplayItem.ReadMoreUp })
        assertTrue(display.filterIsInstance<ThreadDisplayItem.CollapsedCycle>().isEmpty())
        assertEquals(
            listOf(postFixtureUri("root"), postFixtureUri("parent"), postFixtureUri("anchor")),
            display.filterIsInstance<ThreadDisplayItem.Post>().map { it.item.uri },
        )
    }
}
