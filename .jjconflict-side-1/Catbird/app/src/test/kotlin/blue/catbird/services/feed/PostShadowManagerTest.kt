package blue.catbird.services.feed

import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostShadowManagerTest {

    private val manager = PostShadowManager()

    private fun makePost(uri: String = "at://p/1", likeUri: String? = null, likeCount: Int = 3): FeedPost {
        return FeedPost(
            uri = uri,
            cid = "cid1",
            author = FeedAuthor(did = "did:plc:author", handle = "author.bsky.social", displayName = "Author", avatarUrl = null),
            text = "Hello world",
            indexedAt = "2026-01-01T00:00:00Z",
            replyCount = 0,
            repostCount = 0,
            likeCount = likeCount,
            quoteCount = 0,
            isLiked = likeUri != null,
            isReposted = false,
            isBookmarked = false,
            likeUri = likeUri,
            repostUri = null,
            embed = null,
            labels = emptyList(),
            reason = null,
            reply = null
        )
    }

    @Test
    fun pending_like_increments_count_once_and_resolves_to_server_uri() {
        val post = makePost(uri = "at://p/1", likeUri = null, likeCount = 3)
        manager.update("at://p/1") { it.copy(likeUri = ShadowUri.Pending) }
        val pendingMerged = manager.mergeInto(post)
        assertNotNull(pendingMerged)
        assertEquals(4, pendingMerged!!.likeCount)
        assertTrue(pendingMerged.isLiked)

        manager.update("at://p/1") { it.copy(likeUri = ShadowUri.Set("at://did/app.bsky.feed.like/xyz")) }
        val resolvedMerged = manager.mergeInto(post)
        assertNotNull(resolvedMerged)
        assertEquals(4, resolvedMerged!!.likeCount)
        assertEquals("at://did/app.bsky.feed.like/xyz", resolvedMerged.likeUri)
    }

    @Test
    fun deleted_post_returns_null_tombstone() {
        val post = makePost(uri = "at://p/1")
        manager.update("at://p/1") { it.copy(isDeleted = true) }
        val merged = manager.mergeInto(post)
        assertNull("Deleted post should merge to null", merged)
    }
}
