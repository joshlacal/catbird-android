package blue.catbird.services.feed

import blue.catbird.domain.model.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class FeedTunerTest {

  private lateinit var tuner: FeedTuner
  private val defaultSettings = FeedTuner.TunerSettings()

  @Before
  fun setup() {
    tuner = FeedTuner()
  }

  private fun makePost(
    uri: String,
    text: String = "Hello",
    author: FeedAuthor = FeedAuthor("did:alice", "alice.bsky.social", "Alice", null),
    reason: FeedReason? = null,
    reply: FeedReplyRef? = null,
    labels: List<LabelValue> = emptyList(),
  ) = FeedPost(
    uri = uri, cid = "cid-${uri.hashCode()}", author = author, text = text,
    indexedAt = "2026-04-01T00:00:00Z", replyCount = 0, repostCount = 0,
    likeCount = 0, quoteCount = 0, isLiked = false, isReposted = false,
    isBookmarked = false, likeUri = null, repostUri = null, embed = null,
    labels = labels, reason = reason, reply = reply,
  )

  @Test
  fun `standalone posts each produce one slice`() {
    val posts = listOf(makePost("at://p/1"), makePost("at://p/2"))
    val slices = tuner.tune(posts, defaultSettings)
    assertEquals(2, slices.size)
    assertEquals(1, slices[0].items.size)
    assertEquals(1, slices[1].items.size)
  }

  @Test
  fun `reply posts group into thread slice with root`() {
    val root = makePost("at://p/root")
    val reply = makePost(
      "at://p/reply",
      reply = FeedReplyRef(
        parentAuthor = root.author, rootAuthor = root.author,
        parentUri = "at://p/root", rootUri = "at://p/root",
      ),
    )
    val slices = tuner.tune(listOf(root, reply), defaultSettings)
    assertEquals(1, slices.size)
    assertEquals(2, slices[0].items.size)
    assertEquals("at://p/root", slices[0].items[0].post.uri)
    assertEquals("at://p/reply", slices[0].items[1].post.uri)
  }

  @Test
  fun `duplicate URIs are deduplicated`() {
    val post = makePost("at://p/1")
    val slices = tuner.tune(listOf(post, post), defaultSettings)
    assertEquals(1, slices.size)
  }

  @Test
  fun `resetDeduplication allows previously seen URIs`() {
    val post = makePost("at://p/1")
    tuner.tune(listOf(post), defaultSettings)
    tuner.resetDeduplication()
    val slices = tuner.tune(listOf(post), defaultSettings)
    assertEquals(1, slices.size)
  }

  @Test
  fun `hideReposts filters repost reason posts`() {
    val repost = makePost(
      "at://p/1",
      reason = FeedReason.Repost(
        by = FeedAuthor("did:bob", "bob.bsky.social", "Bob", null),
        indexedAt = "2026-04-01T00:00:00Z",
      ),
    )
    val settings = defaultSettings.copy(hideReposts = true)
    val slices = tuner.tune(listOf(repost), settings)
    assertEquals(0, slices.size)
  }

  @Test
  fun `hideReplies filters reply posts`() {
    val reply = makePost(
      "at://p/reply",
      reply = FeedReplyRef(
        parentAuthor = FeedAuthor("did:bob", "bob.bsky.social", "Bob", null),
        rootAuthor = null, parentUri = "at://p/parent", rootUri = "at://p/root",
      ),
    )
    val settings = defaultSettings.copy(hideReplies = true)
    val slices = tuner.tune(listOf(reply), settings)
    assertEquals(0, slices.size)
  }

  @Test
  fun `blockedUsers filters posts by blocked author`() {
    val post = makePost("at://p/1", author = FeedAuthor("did:blocked", "blocked.bsky.social", "Blocked", null))
    val settings = defaultSettings.copy(blockedUsers = setOf("did:blocked"))
    val slices = tuner.tune(listOf(post), settings)
    assertEquals(0, slices.size)
  }

  @Test
  fun `mutedUsers filters posts by muted author`() {
    val post = makePost("at://p/1", author = FeedAuthor("did:muted", "muted.bsky.social", "Muted", null))
    val settings = defaultSettings.copy(mutedUsers = setOf("did:muted"))
    val slices = tuner.tune(listOf(post), settings)
    assertEquals(0, slices.size)
  }

  @Test
  fun `hiddenPosts filters by URI`() {
    val post = makePost("at://p/hidden")
    val settings = defaultSettings.copy(hiddenPosts = setOf("at://p/hidden"))
    val slices = tuner.tune(listOf(post), settings)
    assertEquals(0, slices.size)
  }

  @Test
  fun `display mode is STANDARD for single post`() {
    val slices = tuner.tune(listOf(makePost("at://p/1")), defaultSettings)
    assertEquals(FeedTuner.ThreadDisplayMode.STANDARD, slices[0].displayMode)
  }

  @Test
  fun `display mode is EXPANDED for 3-4 post thread`() {
    val root = makePost("at://p/root")
    val reply1 = makePost("at://p/r1", reply = FeedReplyRef(null, null, "at://p/root", "at://p/root"))
    val reply2 = makePost("at://p/r2", reply = FeedReplyRef(null, null, "at://p/r1", "at://p/root"))
    val slices = tuner.tune(listOf(root, reply1, reply2), defaultSettings)
    assertEquals(1, slices.size)
    assertEquals(FeedTuner.ThreadDisplayMode.EXPANDED, slices[0].displayMode)
  }

  @Test
  fun `display mode is COLLAPSED for 5+ post thread`() {
    val posts = (0..5).map { i ->
      if (i == 0) makePost("at://p/root")
      else makePost("at://p/r$i", reply = FeedReplyRef(null, null, "at://p/r${i-1}", "at://p/root"))
    }
    val slices = tuner.tune(posts, defaultSettings)
    assertEquals(1, slices.size)
    assertEquals(FeedTuner.ThreadDisplayMode.COLLAPSED, slices[0].displayMode)
  }

  @Test
  fun `preserves feed order`() {
    val posts = listOf(makePost("at://p/a"), makePost("at://p/b"), makePost("at://p/c"))
    val slices = tuner.tune(posts, defaultSettings)
    assertEquals("at://p/a", slices[0].items[0].post.uri)
    assertEquals("at://p/b", slices[1].items[0].post.uri)
    assertEquals("at://p/c", slices[2].items[0].post.uri)
  }
}
