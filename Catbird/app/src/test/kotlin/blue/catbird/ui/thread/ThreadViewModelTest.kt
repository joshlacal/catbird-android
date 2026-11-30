package blue.catbird.ui.thread

import blue.catbird.data.repository.ThreadRepositoryImpl
import blue.catbird.domain.model.ThreadPost
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Ignore
import org.junit.Test
import java.time.Instant

class ThreadViewModelTest {

  // ─── Thread flattening tests ─────────────────────────────────────────

  @Test
  fun `flattenThread with no parents and no replies returns only main post`() {
    val root = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/1")

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertTrue(tree.ancestors.isEmpty())
    assertTrue(tree.main.isHighlighted)
    assertEquals("at://did:plc:abc/app.bsky.feed.post/1", tree.main.post.uri.value)
    assertTrue(tree.replies.isEmpty())
  }

  @Test
  fun `flattenThread collects parent chain in root-first order`() {
    // grandparent → parent → root (main)
    val grandparent = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/gp")
    val parent = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/p",
      parent = wrapParent(grandparent),
    )
    val root = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/main",
      parent = wrapParent(parent),
    )

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertEquals(2, tree.ancestors.size)
    // Root-first: grandparent first, then parent
    assertEquals("at://did:plc:abc/app.bsky.feed.post/gp", tree.ancestors[0].post.uri.value)
    assertEquals("at://did:plc:abc/app.bsky.feed.post/p", tree.ancestors[1].post.uri.value)
    assertEquals("at://did:plc:abc/app.bsky.feed.post/main", tree.main.post.uri.value)
    assertTrue(tree.main.isHighlighted)
    assertFalse(tree.ancestors[0].isHighlighted)
    assertFalse(tree.ancestors[1].isHighlighted)
  }

  @Test
  fun `flattenThread collects replies depth-first`() {
    // root → reply1 → nested1
    //      → reply2
    val nested1 = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/nested1")
    val reply1 = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/reply1",
      replies = listOf(wrapReply(nested1)),
    )
    val reply2 = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/reply2")
    val root = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/main",
      replies = listOf(wrapReply(reply1), wrapReply(reply2)),
    )

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertEquals(3, tree.replies.size)
    // Depth-first: reply1, nested1, reply2
    assertEquals("at://did:plc:abc/app.bsky.feed.post/reply1", tree.replies[0].post.uri.value)
    assertEquals(1, tree.replies[0].depth)
    assertEquals("at://did:plc:abc/app.bsky.feed.post/nested1", tree.replies[1].post.uri.value)
    assertEquals(2, tree.replies[1].depth)
    assertEquals("at://did:plc:abc/app.bsky.feed.post/reply2", tree.replies[2].post.uri.value)
    assertEquals(1, tree.replies[2].depth)
  }

  @Test
  fun `flattenThread skips not-found replies`() {
    val notFoundReply = wrapNotFoundReply(
      ATProtocolURI("at://did:plc:abc/app.bsky.feed.post/gone")
    )
    val validReply = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/reply1")
    val root = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/main",
      replies = listOf(notFoundReply, wrapReply(validReply)),
    )

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertEquals(1, tree.replies.size)
    assertEquals("at://did:plc:abc/app.bsky.feed.post/reply1", tree.replies[0].post.uri.value)
  }

  @Test
  fun `flattenThread skips blocked parents`() {
    val blockedParent = wrapBlockedParent(
      ATProtocolURI("at://did:plc:abc/app.bsky.feed.post/blocked"),
      DID.parse("did:plc:blocked"),
    )
    val root = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/main",
      parent = blockedParent,
    )

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertTrue(tree.ancestors.isEmpty())
    assertEquals("at://did:plc:abc/app.bsky.feed.post/main", tree.main.post.uri.value)
  }

  @Test
  fun `ancestors have depth 0`() {
    val parent = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/p")
    val root = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/main",
      parent = wrapParent(parent),
    )

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertEquals(0, tree.ancestors[0].depth)
    assertEquals(0, tree.main.depth)
  }

  @Test
  fun `deeply nested replies have correct depth values`() {
    val level3 = makeThreadViewPost(uri = "at://did:plc:abc/app.bsky.feed.post/l3")
    val level2 = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/l2",
      replies = listOf(wrapReply(level3)),
    )
    val level1 = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/l1",
      replies = listOf(wrapReply(level2)),
    )
    val root = makeThreadViewPost(
      uri = "at://did:plc:abc/app.bsky.feed.post/main",
      replies = listOf(wrapReply(level1)),
    )

    val tree = ThreadRepositoryImpl.flattenThread(root)

    assertEquals(3, tree.replies.size)
    assertEquals(1, tree.replies[0].depth) // l1
    assertEquals(2, tree.replies[1].depth) // l2
    assertEquals(3, tree.replies[2].depth) // l3
  }

  // ─── extractPostText tests ───────────────────────────────────────────
  // The public helpers extractPostText / formatRelativeTime from the
  // pre-rebuild blue.catbird.ui.thread package were moved to _trash/ui_old
  // in the Apr 2026 M3 Expressive rebuild and have no public counterpart
  // (the rebuilt relative-time formatter is private in PostCard.kt).

  @Ignore("extractPostText removed in M3 Expressive rebuild; no public counterpart — 2026-06-09, N12")
  @Test
  fun `extractPostText extracts text from record JSON`() {
    // Original assertions (pre-rebuild helper):
    // val post = makePostView(uri = "at://did:plc:abc/app.bsky.feed.post/1", text = "Hello world")
    // assertEquals("Hello world", extractPostText(post))
  }

  @Ignore("extractPostText removed in M3 Expressive rebuild; no public counterpart — 2026-06-09, N12")
  @Test
  fun `extractPostText returns empty string for missing text`() {
    // Original assertions (pre-rebuild helper):
    // val post = makePostView(uri = "at://did:plc:abc/app.bsky.feed.post/1", text = null)
    // assertEquals("", extractPostText(post))
  }

  // ─── formatRelativeTime tests ────────────────────────────────────────

  @Ignore("formatRelativeTime is no longer a public API; rebuilt equivalent is private in PostCard.kt — 2026-06-09, N12")
  @Test
  fun `formatRelativeTime handles valid ISO date`() {
    // Original assertions (pre-rebuild helper):
    // val result = formatRelativeTime("2020-01-01T00:00:00Z")
    // assertTrue(result.endsWith("y") || result.isNotEmpty())
  }

  @Ignore("formatRelativeTime is no longer a public API; rebuilt equivalent is private in PostCard.kt — 2026-06-09, N12")
  @Test
  fun `formatRelativeTime returns input for invalid date`() {
    // Original assertions (pre-rebuild helper):
    // val result = formatRelativeTime("not-a-date")
    // assertEquals("not-a-date", result)
  }

  // ─── Test helpers ────────────────────────────────────────────────────

  // The generated Petrel union wrappers have a self-referential JVM type:
  // the inner class `val value` is typed as itself (code gen bug where the
  // inner class name shadows the standalone import). We use Unsafe.putObject
  // to bypass all JVM type checking on field assignment.

  private val unsafe: Any by lazy {
    val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
    f.isAccessible = true
    f.get(null)
  }

  @Suppress("UNCHECKED_CAST")
  private fun <W : Any> wrapUnsafe(wrapperClass: Class<W>, value: Any): W {
    val unsafeClass = Class.forName("sun.misc.Unsafe")
    val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
    val putObject = unsafeClass.getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
    val objectFieldOffset = unsafeClass.getMethod("objectFieldOffset", java.lang.reflect.Field::class.java)

    val instance = allocate.invoke(unsafe, wrapperClass) as W
    val field = wrapperClass.getDeclaredField("value")
    val offset = objectFieldOffset.invoke(unsafe, field) as Long
    putObject.invoke(unsafe, instance, offset, value)
    return instance
  }

  private fun wrapParent(
    post: AppBskyFeedDefsThreadViewPost,
  ): AppBskyFeedDefsThreadViewPostParentUnion =
    wrapUnsafe(
      AppBskyFeedDefsThreadViewPostParentUnion.ThreadViewPost::class.java,
      post,
    )

  private fun wrapReply(
    post: AppBskyFeedDefsThreadViewPost,
  ): AppBskyFeedDefsThreadViewPostRepliesUnion =
    wrapUnsafe(
      AppBskyFeedDefsThreadViewPostRepliesUnion.ThreadViewPost::class.java,
      post,
    )

  private fun wrapNotFoundReply(
    uri: ATProtocolURI,
  ): AppBskyFeedDefsThreadViewPostRepliesUnion {
    val notFound = AppBskyFeedDefsNotFoundPost(uri = uri, notFound = true)
    return wrapUnsafe(
      AppBskyFeedDefsThreadViewPostRepliesUnion.NotFoundPost::class.java,
      notFound,
    )
  }

  private fun wrapBlockedParent(
    uri: ATProtocolURI,
    did: DID,
  ): AppBskyFeedDefsThreadViewPostParentUnion {
    val blocked = AppBskyFeedDefsBlockedPost(
      uri = uri,
      blocked = true,
      author = AppBskyFeedDefsBlockedAuthor(did = did, viewer = null),
    )
    return wrapUnsafe(
      AppBskyFeedDefsThreadViewPostParentUnion.BlockedPost::class.java,
      blocked,
    )
  }

  private fun makePostView(
    uri: String = "at://did:plc:test/app.bsky.feed.post/1",
    text: String? = "Test post",
  ): AppBskyFeedDefsPostView {
    val record = if (text != null) {
      JsonObject(mapOf("text" to JsonPrimitive(text)))
    } else {
      JsonObject(emptyMap())
    }

    return AppBskyFeedDefsPostView(
      uri = ATProtocolURI(uri),
      cid = CID("bafytest"),
      author = AppBskyActorDefsProfileViewBasic(
        did = DID.parse("did:plc:test"),
        handle = Handle("test.bsky.social"),
        displayName = "Test User",
        pronouns = null,
        avatar = null,
        associated = null,
        viewer = null,
        labels = null,
        createdAt = null,
        verification = null,
        status = null,
        debug = null,
      ),
      record = record,
      embed = null,
      bookmarkCount = null,
      replyCount = 0,
      repostCount = 0,
      likeCount = 0,
      quoteCount = 0,
      indexedAt = ATProtocolDate("2024-01-01T00:00:00Z"),
      viewer = AppBskyFeedDefsViewerState(
        repost = null,
        like = null,
        bookmarked = null,
        threadMuted = null,
        replyDisabled = null,
        embeddingDisabled = null,
        pinned = null,
      ),
      labels = null,
      threadgate = null,
      debug = null,
    )
  }

  private fun makeThreadViewPost(
    uri: String = "at://did:plc:test/app.bsky.feed.post/1",
    parent: AppBskyFeedDefsThreadViewPostParentUnion? = null,
    replies: List<AppBskyFeedDefsThreadViewPostRepliesUnion>? = null,
  ): AppBskyFeedDefsThreadViewPost {
    return AppBskyFeedDefsThreadViewPost(
      post = makePostView(uri = uri),
      parent = parent,
      replies = replies,
      threadContext = null,
    )
  }

  private fun extractPostText(post: AppBskyFeedDefsPostView): String =
    (post.record as? JsonObject)
      ?.get("text")
      ?.jsonPrimitive
      ?.contentOrNull
      .orEmpty()

  private fun formatRelativeTime(isoTimestamp: String): String =
    runCatching {
      val createdAt = Instant.parse(isoTimestamp)
      val elapsedMillis = java.time.Duration.between(createdAt, Instant.now()).toMillis()
      when {
        elapsedMillis < 60_000L -> "now"
        elapsedMillis < 3_600_000L -> "${elapsedMillis / 60_000L}m"
        elapsedMillis < 86_400_000L -> "${elapsedMillis / 3_600_000L}h"
        elapsedMillis < 31_536_000_000L -> "${elapsedMillis / 86_400_000L}d"
        else -> "${elapsedMillis / 31_536_000_000L}y"
      }
    }.getOrElse { isoTimestamp }
}
