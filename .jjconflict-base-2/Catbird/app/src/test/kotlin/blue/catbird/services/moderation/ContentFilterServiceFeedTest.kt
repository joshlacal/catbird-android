package blue.catbird.services.moderation

import blue.catbird.domain.model.*
import blue.catbird.services.feed.FeedTuner
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ContentFilterServiceFeedTest {

  private lateinit var service: ContentFilterService

  @Before
  fun setup() {
    service = ContentFilterService()
  }

  private fun makePost(
    uri: String,
    author: FeedAuthor = FeedAuthor("did:alice", "alice.bsky.social", "Alice", null),
    labels: List<LabelValue> = emptyList(),
    reason: FeedReason? = null,
    reply: FeedReplyRef? = null,
  ) = FeedPost(
    uri = uri, cid = "cid", author = author, text = "Hello",
    indexedAt = "2026-04-01T00:00:00Z", replyCount = 0, repostCount = 0,
    likeCount = 0, quoteCount = 0, isLiked = false, isReposted = false,
    isBookmarked = false, likeUri = null, repostUri = null, embed = null,
    labels = labels, reason = reason, reply = reply,
  )

  @Test
  fun `filterPosts removes blocked users`() {
    val settings = FeedTuner.TunerSettings(blockedUsers = setOf("did:blocked"))
    val posts = listOf(
      makePost("at://p/1"),
      makePost("at://p/2", author = FeedAuthor("did:blocked", "blocked", "Blocked", null)),
    )
    val filtered = service.filterPosts(posts, settings, LabelPreferences.DEFAULT)
    assertEquals(1, filtered.size)
    assertEquals("at://p/1", filtered[0].uri)
  }

  @Test
  fun `filterPosts removes muted users`() {
    val settings = FeedTuner.TunerSettings(mutedUsers = setOf("did:muted"))
    val posts = listOf(
      makePost("at://p/1", author = FeedAuthor("did:muted", "muted", "Muted", null)),
    )
    val filtered = service.filterPosts(posts, settings, LabelPreferences.DEFAULT)
    assertEquals(0, filtered.size)
  }

  @Test
  fun `filterPosts removes hidden posts`() {
    val settings = FeedTuner.TunerSettings(hiddenPosts = setOf("at://p/hidden"))
    val posts = listOf(makePost("at://p/hidden"), makePost("at://p/visible"))
    val filtered = service.filterPosts(posts, settings, LabelPreferences.DEFAULT)
    assertEquals(1, filtered.size)
    assertEquals("at://p/visible", filtered[0].uri)
  }

  @Test
  fun `filterPosts hides replies when setting enabled`() {
    val settings = FeedTuner.TunerSettings(hideReplies = true)
    val reply = makePost(
      "at://p/reply",
      reply = FeedReplyRef(
        parentAuthor = FeedAuthor("did:bob", "bob", "Bob", null),
        rootAuthor = null, parentUri = "at://p/parent", rootUri = "at://p/root",
      ),
    )
    val filtered = service.filterPosts(listOf(reply), settings, LabelPreferences.DEFAULT)
    assertEquals(0, filtered.size)
  }

  @Test
  fun `filterPosts hides reposts when setting enabled`() {
    val settings = FeedTuner.TunerSettings(hideReposts = true)
    val repost = makePost(
      "at://p/1",
      reason = FeedReason.Repost(FeedAuthor("did:bob", "bob", "Bob", null), "2026-04-01T00:00:00Z"),
    )
    val filtered = service.filterPosts(listOf(repost), settings, LabelPreferences.DEFAULT)
    assertEquals(0, filtered.size)
  }

  @Test
  fun `filterPosts hides posts with HIDE label`() {
    val posts = listOf(makePost("at://p/1", labels = listOf(LabelValue("porn", src = "did:plc:author", uri = "at://p/1", cts = "2026-04-01T00:00:00Z"))))
    val settings = FeedTuner.TunerSettings()
    val filtered = service.filterPosts(posts, settings, LabelPreferences.DEFAULT)
    assertEquals(0, filtered.size)
  }

  @Test
  fun `shouldShowPost returns true for clean post`() {
    val post = makePost("at://p/1")
    assertTrue(service.shouldShowPost(post, FeedTuner.TunerSettings(), LabelPreferences.DEFAULT))
  }
}
