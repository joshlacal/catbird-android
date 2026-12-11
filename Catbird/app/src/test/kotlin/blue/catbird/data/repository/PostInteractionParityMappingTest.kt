package blue.catbird.data.repository

import blue.catbird.data.local.db.AppDatabaseConverters
import blue.catbird.data.local.entities.toEntity
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsFeedViewPost
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.ui.components.toPostCardData
import blue.catbird.util.recordFixtureCid
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostInteractionParityMappingTest {
    @Test
    fun restrictedPostPreservesItsGatesAndCreationDateInFeedSearchAndCache() {
        val postDate = "2026-12-08T12:30:00Z"
        val view =
            AppBskyFeedDefsPostView(
                uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/1"),
                cid = CID(recordFixtureCid("gated-post")),
                author = AppBskyActorDefsProfileViewBasic(did = DID.parse("did:plc:alice"), handle = Handle("alice.test")),
                record =
                    buildJsonObject {
                        put("text", "Hello")
                        put("createdAt", postDate)
                    },
                indexedAt = ATProtocolDate("2026-12-10T01:00:00Z"),
                viewer = AppBskyFeedDefsViewerState(replyDisabled = true, embeddingDisabled = true),
            )
        for (post in listOf(requireNotNull(view.toFeedPost()), requireNotNull(AppBskyFeedDefsFeedViewPost(post = view).toDomainModel()))) {
            val cached = post.toEntity("home", "did:plc:viewer", 0).toDomainModel()
            for (card in listOf(post.toPostCardData(), cached.toPostCardData())) {
                assertTrue(card.viewerReplyDisabled)
                assertTrue(card.viewerEmbeddingDisabled)
                assertEquals(postDate, card.createdAt)
            }
        }
        val context = view.toThreadContext()
        val restored = requireNotNull(AppDatabaseConverters.decodeThreadContextPost(AppDatabaseConverters.encodeThreadContextPost(context)))
        assertTrue(restored.viewerReplyDisabled)
        assertTrue(restored.viewerEmbeddingDisabled)
    }
}
