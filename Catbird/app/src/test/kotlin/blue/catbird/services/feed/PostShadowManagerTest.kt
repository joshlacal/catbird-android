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

    @Test
    fun tracks_mutated_uris_across_bursts_and_invalidates_on_clearAll() {
        val startRev = manager.revision.value
        manager.update("at://p/1") { it.copy(likeUri = ShadowUri.Pending) }
        manager.update("at://p/2") { it.copy(repostUri = ShadowUri.Pending) }
        val burstRev = manager.revision.value

        assertEquals("at://p/2", manager.lastEvent.value.uri)
        assertEquals(burstRev, manager.lastEvent.value.revision)
        assertEquals(setOf("at://p/1", "at://p/2"), manager.changedUrisSince(startRev, burstRev))

        manager.clearAll()
        val clearedRev = manager.revision.value
        assertNull(manager.lastEvent.value.uri)
        assertNull("clearAll must force full Stage B resync", manager.changedUrisSince(startRev, clearedRev))
    }

    @Test
    fun concurrent_updates_publish_monotonic_revision_without_losing_uris() {
        val threadCount = 8
        val perThread = 10
        val total = threadCount * perThread
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threadCount)
        try {
            val latch = java.util.concurrent.CountDownLatch(1)
            val futures = (0 until threadCount).map { t ->
                pool.submit {
                    latch.await()
                    for (i in 0 until perThread) {
                        val uri = "at://p/$t/$i"
                        manager.update(uri) { it.copy(likeUri = ShadowUri.Pending) }
                    }
                }
            }
            latch.countDown()
            futures.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        val finalRev = manager.revision.value
        assertEquals(total.toLong(), finalRev)
        assertEquals(finalRev, manager.lastEvent.value.revision)
        val changed = manager.changedUrisSince(0L, finalRev)
        assertNotNull(changed)
        assertEquals(total, changed!!.size)
    }
}
