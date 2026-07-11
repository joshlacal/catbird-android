package blue.catbird.data.repository

import blue.catbird.domain.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Tests for domain-model construction helpers and utility functions
 * used by the Feed system. Repository API calls are not tested here
 * since they require a live ATProtoClient; those are covered by
 * integration/E2E tests.
 */
class FeedRepositoryTest {

  // ── Domain model construction ──────────────────────────────────────

  @Test
  fun `FeedPost domain model holds all fields`() {
    val author = FeedAuthor(
      did = "did:plc:abc123",
      handle = "alice.bsky.social",
      displayName = "Alice",
      avatarUrl = "https://cdn.example.com/avatar.jpg",
    )
    val post = FeedPost(
      uri = "at://did:plc:abc123/app.bsky.feed.post/tid1",
      cid = "bafyreig...",
      author = author,
      text = "Hello world!",
      indexedAt = "2024-06-15T12:00:00.000Z",
      replyCount = 3,
      repostCount = 5,
      likeCount = 10,
      quoteCount = 1,
      isLiked = true,
      isReposted = false,
      isBookmarked = false,
      likeUri = "at://did:plc:abc123/app.bsky.feed.like/tid2",
      repostUri = null,
      embed = null,
      labels = listOf("nudity"),
      reason = null,
      reply = null,
    )

    assertEquals("Hello world!", post.text)
    assertEquals(10, post.likeCount)
    assertTrue(post.isLiked)
    assertEquals(listOf("nudity"), post.labels)
  }

  @Test
  fun `FeedEmbed Images holds image list`() {
    val images = listOf(
      FeedImage("thumb1", "full1", "alt1", 16 to 9),
      FeedImage("thumb2", "full2", "alt2", null),
    )
    val embed = FeedEmbed.Images(images)
    assertEquals(2, embed.images.size)
    assertEquals(16 to 9, embed.images[0].aspectRatio)
    assertNull(embed.images[1].aspectRatio)
  }

  @Test
  fun `FeedEmbed External holds link fields`() {
    val link = ExternalLink(
      uri = "https://example.com/article",
      title = "Article",
      description = "A great article",
      thumb = "https://example.com/thumb.jpg",
    )
    val embed = FeedEmbed.External(link)
    assertEquals("https://example.com/article", embed.link.uri)
    assertEquals("Article", embed.link.title)
  }

  @Test
  fun `FeedEmbed Video holds playlist thumbnail and alt`() {
    val embed = FeedEmbed.Video(
      thumbnail = "https://cdn.example.com/thumb.jpg",
      playlist = "https://cdn.example.com/playlist.m3u8",
      alt = "A short clip",
    )
    assertEquals("https://cdn.example.com/playlist.m3u8", embed.playlist)
    assertEquals("https://cdn.example.com/thumb.jpg", embed.thumbnail)
    assertEquals("A short clip", embed.alt)
  }

  @Test
  fun `FeedEmbed RecordWithMedia carries quote post and media`() {
    val quote = QuotePost(
      uri = "at://did:plc:abc/app.bsky.feed.post/tid",
      cid = "bafy...",
      author = FeedAuthor("did:plc:abc", "quoted.bsky.social", "Quoted", null),
      text = "Quoted body",
      indexedAt = "2024-06-15T12:00:00.000Z",
      embed = null,
    )
    val media: FeedEmbed = FeedEmbed.Images(listOf(FeedImage("t", "f", "alt", 1 to 1)))
    val embed = FeedEmbed.RecordWithMedia(post = quote, media = media)
    assertEquals("Quoted body", embed.post.text)
    val embedMedia = embed.media
    assertTrue(embedMedia is FeedEmbed.Images)
    assertEquals(1, (embedMedia as FeedEmbed.Images).images.size)
  }

  @Test
  fun `QuotePost can be marked as not found`() {
    val post = QuotePost(
      uri = "at://x",
      cid = "",
      author = FeedAuthor("", "", null, null),
      text = "",
      indexedAt = "",
      embed = null,
      isNotFound = true,
    )
    assertTrue(post.isNotFound)
  }

  @Test
  fun `FeedReason Repost carries author`() {
    val by = FeedAuthor("did:plc:bob", "bob.bsky.social", "Bob", null)
    val reason = FeedReason.Repost(by = by, indexedAt = "2024-06-15T12:00:00Z")
    assertTrue(reason is FeedReason.Repost)
    assertEquals("Bob", (reason as FeedReason.Repost).by.displayName)
  }

  @Test
  fun `FeedReplyRef holds parent and root`() {
    val parent = FeedAuthor("did:plc:p", "parent.bsky.social", "Parent", null)
    val root = FeedAuthor("did:plc:r", "root.bsky.social", "Root", null)
    val ref = FeedReplyRef(parentAuthor = parent, rootAuthor = root)
    assertEquals("Parent", ref.parentAuthor?.displayName)
    assertEquals("Root", ref.rootAuthor?.displayName)
  }

  // ── Relative time formatting ────────────────────────────────────────
  // The public helper blue.catbird.ui.feed.components.formatRelativeTime was
  // moved to _trash/ui_old in the Apr 2026 M3 Expressive rebuild. The rebuilt
  // equivalent is a private fun in ui/components/PostCard.kt (same semantics:
  // blank -> "", unparseable -> input) and is not reachable from unit tests.

  @Ignore("formatRelativeTime is no longer a public API; rebuilt equivalent is private in PostCard.kt — 2026-06-09, N12")
  @Test
  fun `formatRelativeTime handles invalid input gracefully`() {
    // Original assertion (pre-rebuild public helper):
    // assertEquals("garbage", formatRelativeTime("garbage"))
  }

  @Ignore("formatRelativeTime is no longer a public API; rebuilt equivalent is private in PostCard.kt — 2026-06-09, N12")
  @Test
  fun `formatRelativeTime handles empty string`() {
    // Original assertion (pre-rebuild public helper):
    // assertEquals("", formatRelativeTime(""))
  }

  // ── FeedState sealed class ──────────────────────────────────────────

  @Test
  fun `FeedState Success provides cursor and hasMore`() {
    val state = FeedState.Success(posts = emptyList(), cursor = "abc", hasMore = true)
    assertEquals("abc", state.cursor)
    assertTrue(state.hasMore)
  }

  @Test
  fun `FeedState Error provides message`() {
    val state = FeedState.Error("timeout")
    assertEquals("timeout", state.message)
  }
}
