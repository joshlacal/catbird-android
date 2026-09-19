package blue.catbird.ui.feed

import org.junit.Ignore
import org.junit.Test

/**
 * FeedPostViewModel was moved to _trash/ui_old/ in the April 2026 M3 Expressive rebuild. Per-post interaction shadow state now lives in services.feed.PostShadowManager (covered by PostShadowManagerTest).
 *
 * The original test class is preserved verbatim in the comment block at the
 * bottom of this file so it can be revived when the feature is rebuilt.
 * Do not delete; see backlog item N12.
 */
@Ignore("FeedPostViewModel moved to _trash/ui_old in Apr 2026 rebuild; per-post shadow state now lives in services.feed.PostShadowManager — 2026-06-09, N12")
class FeedPostViewModelTest {
    @Test
    fun placeholderUntilFeatureIsRebuilt() {
        // Intentionally empty: class-level @Ignore keeps this suite skipped.
    }
}

/* ───────────────────── Original pre-rebuild tests (commented) ───────────────────── */
// package blue.catbird.ui.feed
// 
// import blue.catbird.domain.model.*
// import blue.catbird.services.feed.PostShadowManager
// import org.junit.Assert.*
// import org.junit.Before
// import org.junit.Test
// 
// class FeedPostViewModelTest {
// 
//   private lateinit var shadowManager: PostShadowManager
//   private lateinit var viewModel: FeedPostViewModel
// 
//   private val testPost = FeedPost(
//     uri = "at://did:alice/app.bsky.feed.post/abc",
//     cid = "cid-abc",
//     author = FeedAuthor("did:alice", "alice.bsky.social", "Alice", null),
//     text = "Hello world",
//     indexedAt = "2026-04-01T00:00:00Z",
//     replyCount = 3, repostCount = 5, likeCount = 10, quoteCount = 1,
//     isLiked = true, isReposted = false, isBookmarked = false,
//     likeUri = "at://did:alice/app.bsky.feed.like/xyz",
//     repostUri = null, embed = null, labels = emptyList(),
//     reason = null, reply = null,
//   )
// 
//   @Before
//   fun setup() {
//     shadowManager = PostShadowManager()
//     viewModel = FeedPostViewModel(testPost, shadowManager)
//   }
// 
//   @Test
//   fun `initializeShadow populates shadow from post`() {
//     viewModel.initializeShadow()
//     val shadow = shadowManager.getShadow(testPost.uri)!!
//     assertEquals("at://did:alice/app.bsky.feed.like/xyz", shadow.likeUri)
//     assertEquals(10, shadow.likeCount)
//     assertEquals(5, shadow.repostCount)
//     assertEquals(3, shadow.replyCount)
//   }
// 
//   @Test
//   fun `isLiked reads from shadow when available`() {
//     viewModel.initializeShadow()
//     assertTrue(viewModel.isLiked)
//     shadowManager.setLiked(testPost.uri, null)
//     assertFalse(viewModel.isLiked)
//   }
// 
//   @Test
//   fun `isLiked falls back to post when no shadow`() {
//     assertTrue(viewModel.isLiked)
//   }
// 
//   @Test
//   fun `likeCount reads from shadow when available`() {
//     viewModel.initializeShadow()
//     assertEquals(10, viewModel.likeCount)
//     shadowManager.setLikeCount(testPost.uri, 42)
//     assertEquals(42, viewModel.likeCount)
//   }
// 
//   @Test
//   fun `likeCount falls back to post when no shadow`() {
//     assertEquals(10, viewModel.likeCount)
//   }
// 
//   @Test
//   fun `updatePost preserves shadow state`() {
//     viewModel.initializeShadow()
//     shadowManager.setLiked(testPost.uri, null)
//     val updatedPost = testPost.copy(text = "Updated")
//     viewModel.updatePost(updatedPost)
//     assertEquals("Updated", viewModel.post.text)
//     assertFalse(viewModel.isLiked)
//   }
// }
