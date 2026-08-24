package blue.catbird.data.repository

import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyActorDefsViewerState
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedDefsViewerState
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.interactions.PostInteractionService
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PostInteractionRepositoryTest {

    private val service = mockk<PostInteractionService>(relaxed = true)
    private val shadow = PostShadowManager()
    private val repo = PostInteractionRepository(service, shadow)

    private fun testFeedPost(
        uri: String = "at://did:plc:author/app.bsky.feed.post/123",
        cid: String = "bafytest",
        likeCount: Int = 5,
        isLiked: Boolean = false,
        likeUri: String? = null,
    ) = FeedPost(
        uri = uri,
        cid = cid,
        author = FeedAuthor(did = "did:plc:author", handle = "author.bsky.social", displayName = "Author", avatarUrl = null),
        text = "Hello world",
        indexedAt = "2026-01-01T00:00:00Z",
        replyCount = 0,
        repostCount = 0,
        likeCount = likeCount,
        quoteCount = 0,
        isLiked = isLiked,
        isReposted = false,
        isBookmarked = false,
        likeUri = likeUri,
        repostUri = null,
        embed = null,
        labels = emptyList(),
        reason = null,
        reply = null
    )

    private fun testPostView(
        authorDid: String = "did:plc:author",
        isBlocked: Boolean = false,
        replyDisabled: Boolean = false,
        embeddingDisabled: Boolean = false,
    ) = AppBskyFeedDefsPostView(
        uri = ATProtocolURI("at://$authorDid/app.bsky.feed.post/123"),
        cid = CID("bafytest"),
        author = AppBskyActorDefsProfileViewBasic(
            did = DID.parse(authorDid),
            handle = Handle("author.bsky.social"),
            viewer = AppBskyActorDefsViewerState(
                blocking = if (isBlocked) ATProtocolURI("at://did:plc:me/app.bsky.graph.block/1") else null
            )
        ),
        record = kotlinx.serialization.json.buildJsonObject {},
        indexedAt = blue.catbird.petrel.core.types.ATProtocolDate("2026-01-01T00:00:00Z"),
        viewer = AppBskyFeedDefsViewerState(
            replyDisabled = replyDisabled,
            embeddingDisabled = embeddingDisabled
        )
    )

    @Test
    fun canInteract_blockedAuthor_returnsBlockedAuthor() {
        val post = testPostView(isBlocked = true)
        val gate = repo.canInteract(post)
        assertEquals(InteractionGate.BlockedAuthor, gate)
    }

    @Test
    fun canInteract_replyDisabled_returnsReplyDisabled() {
        val post = testPostView(replyDisabled = true)
        val gate = repo.canInteract(post)
        assertEquals(InteractionGate.ReplyDisabled, gate)
    }

    @Test
    fun canInteract_embeddingDisabled_returnsEmbeddingDisabled() {
        val post = testPostView(embeddingDisabled = true)
        val gate = repo.canInteract(post)
        assertEquals(InteractionGate.EmbeddingDisabled, gate)
    }

    @Test
    fun canInteract_allowed_returnsAllowed() {
        val post = testPostView()
        val gate = repo.canInteract(post)
        assertEquals(InteractionGate.Allowed, gate)
    }

    @Test
    fun toggleLike_delegatesToService() = runTest {
        val post = testFeedPost()
        coEvery { service.toggleLike(any(), any()) } returns Result.success(Unit)

        val result = repo.toggleLike(post)
        assertTrue(result.isSuccess)
    }

    @Test
    fun toggleRepost_delegatesToService() = runTest {
        val post = testFeedPost()
        coEvery { service.toggleRepost(any(), any()) } returns Result.success(Unit)

        val result = repo.toggleRepost(post)
        assertTrue(result.isSuccess)
    }
}
