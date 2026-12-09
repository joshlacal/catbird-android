package blue.catbird.services.deeplink

import android.app.Application
import android.net.Uri
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deep-link resolution tests.
 *
 * Repaired for the Apr 2026 M3 Expressive rebuild (N12): the pre-rebuild
 * blue.catbird.services.deeplink.DeepLinkResolver (sealed DeepLinkResult /
 * NavigationDestination hierarchy) was moved to _trash/services_old. The
 * rebuilt equivalent is [blue.catbird.navigation.DeepLinkHandler], which
 * returns a flat DeepLinkResult(route, oauthCallbackUrl, shareText) keyed
 * to [Routes] route strings. Tests below are rewritten against that API;
 * destinations the rebuilt handler no longer supports (ListFeed, ListDetail,
 * HashtagView tag extraction, search query extraction, E2E commands,
 * http:// scheme) are @Ignore'd with reasons.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeepLinkResolverTest {

  private fun resolve(uri: String): DeepLinkHandler.DeepLinkResult =
    DeepLinkHandler.parseUri(Uri.parse(uri))

  /** The rebuilt handler signals "unrecognized" with an all-null result. */
  private fun assertUnhandled(result: DeepLinkHandler.DeepLinkResult) {
    assertNull("expected no route", result.route)
    assertNull("expected no oauth callback", result.oauthCallbackUrl)
    assertNull("expected no share text", result.shareText)
  }

  @Test
  fun `gateway OAuth callback accepts a single exchange code`() {
    val code = "A".repeat(43)
    val callback = "https://catbird.blue/oauth/callback?code=$code"
    val result = resolve(callback)

    assertEquals(callback, result.oauthCallbackUrl)
  }

  @Test
  fun `gateway OAuth callback rejects legacy session id fragment`() {
    val result = resolve("https://catbird.blue/oauth/callback#session_id=legacy-secret")

    assertUnhandled(result)
  }

  @Test
  fun `gateway OAuth callback rejects duplicate exchange codes`() {
    val result = resolve(
      "https://catbird.blue/oauth/callback?code=first&code=second",
    )

    assertUnhandled(result)
  }

  @Test
  fun `gateway OAuth callback rejects malformed exchange codes`() {
    val callbacks = listOf(
      "https://catbird.blue/oauth/callback?code=short",
      "https://catbird.blue/oauth/callback?code=${"A".repeat(42)}",
      "https://catbird.blue/oauth/callback?code=${"A".repeat(44)}",
      "https://catbird.blue/oauth/callback?code=${"A".repeat(42)}%2F",
      "https://catbird.blue/oauth/callback?%63ode=${"A".repeat(43)}",
    )

    callbacks.forEach { assertUnhandled(resolve(it)) }
  }

  @Test
  fun `gateway OAuth callback rejects authority path and state variations`() {
    val code = "A".repeat(43)
    val callbacks = listOf(
      "https://user@catbird.blue/oauth/callback?code=$code",
      "https://catbird.blue:443/oauth/callback?code=$code",
      "https://catbird.blue:8443/oauth/callback?code=$code",
      "https://CATBIRD.BLUE/oauth/callback?code=$code",
      "https://catbird.blue/oauth/callback/?code=$code",
      "https://catbird.blue/oauth/callback?code=$code&state=extra",
      "https://catbird.blue/oauth/callback?code=$code#fragment",
      "blue.catbird://oauth/callback?code=$code",
    )

    callbacks.forEach { assertUnhandled(resolve(it)) }
  }

  // -----------------------------------------------------------------------
  // AT Protocol URIs
  // -----------------------------------------------------------------------

  @Test
  fun `at post URI with DID routes to thread`() {
    val atUri = "at://did:plc:abc123/app.bsky.feed.post/xyz789"
    val result = resolve(atUri)
    // Pre-rebuild this was NavigationDestination.PostDetail; the rebuilt
    // navigation graph has a single thread route for post detail.
    assertEquals(Routes.thread(atUri), result.route)
  }

  @Test
  fun `at post URI with handle routes to thread`() {
    val atUri = "at://alice.bsky.social/app.bsky.feed.post/abc"
    val result = resolve(atUri)
    assertEquals(Routes.thread(atUri), result.route)
  }

  @Ignore("ListFeed deep-link destination removed in M3 Expressive rebuild; rebuilt DeepLinkHandler falls back to a profile route for non-post at:// URIs — 2026-06-10, N12")
  @Test
  fun `at URI for list resolves to ListFeed`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("at://did:plc:abc/app.bsky.graph.list/mylist"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // assertTrue((result as DeepLinkResult.Navigate).destination is NavigationDestination.ListFeed)
  }

  @Ignore("ListFeed deep-link destination removed in M3 Expressive rebuild; rebuilt DeepLinkHandler falls back to a profile route for non-post at:// URIs — 2026-06-10, N12")
  @Test
  fun `at URI for feed generator resolves to ListFeed`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("at://did:plc:abc/app.bsky.feed.generator/whats-hot"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // assertTrue((result as DeepLinkResult.Navigate).destination is NavigationDestination.ListFeed)
  }

  @Test
  fun `at URI for non-post collection falls back to profile route`() {
    // Pre-rebuild behavior: unknown at:// collections resolved to
    // DeepLinkResult.Unknown. The rebuilt DeepLinkHandler deliberately
    // falls back to "try as profile" using the URI authority.
    val result = resolve("at://did:plc:abc/app.bsky.actor.profile/self")
    assertEquals(Routes.profile("did:plc:abc"), result.route)
  }

  // -----------------------------------------------------------------------
  // bsky.app web URLs — profile paths
  // -----------------------------------------------------------------------

  @Test
  fun `bsky app profile URL routes to profile`() {
    val result = resolve("https://bsky.app/profile/alice.bsky.social")
    assertEquals(Routes.profile("alice.bsky.social"), result.route)
  }

  @Test
  fun `bsky app post URL routes to thread with reconstructed at-uri`() {
    val result = resolve("https://bsky.app/profile/alice.bsky.social/post/abc123")
    assertEquals(
      Routes.thread("at://alice.bsky.social/app.bsky.feed.post/abc123"),
      result.route,
    )
  }

  @Ignore("ListFeed deep-link destination removed in M3 Expressive rebuild; /profile/{handle}/feed/{rkey} now falls back to the author's profile route — 2026-06-10, N12")
  @Test
  fun `bsky app feed URL resolves to ListFeed`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("https://bsky.app/profile/alice.bsky.social/feed/whats-hot"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // val dest = (result as DeepLinkResult.Navigate).destination
    // assertTrue(dest is NavigationDestination.ListFeed)
    // assertEquals("at://alice.bsky.social/app.bsky.feed.generator/whats-hot",
    //   (dest as NavigationDestination.ListFeed).atUri)
  }

  @Ignore("ListDetail deep-link destination removed in M3 Expressive rebuild; /profile/{handle}/lists/{rkey} now falls back to the author's profile route — 2026-06-10, N12")
  @Test
  fun `bsky app lists URL resolves to ListDetail`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("https://bsky.app/profile/alice.bsky.social/lists/mylist"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // val dest = (result as DeepLinkResult.Navigate).destination
    // assertTrue(dest is NavigationDestination.ListDetail)
    // assertEquals("at://alice.bsky.social/app.bsky.graph.list/mylist",
    //   (dest as NavigationDestination.ListDetail).atUri)
  }

  // -----------------------------------------------------------------------
  // bsky.app web URLs — non-profile paths
  // -----------------------------------------------------------------------

  @Ignore("HashtagView destination (with tag extraction) removed in M3 Expressive rebuild; hashtag links now route to the bare search tab — 2026-06-10, N12")
  @Test
  fun `bsky app hashtag URL resolves to HashtagView`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("https://bsky.app/hashtag/kotlin"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // val dest = (result as DeepLinkResult.Navigate).destination
    // assertTrue(dest is NavigationDestination.HashtagView)
    // assertEquals("kotlin", (dest as NavigationDestination.HashtagView).tag)
  }

  @Test
  fun `bsky app hashtag URL routes to search tab`() {
    val result = resolve("https://bsky.app/hashtag/kotlin")
    assertEquals(Routes.hashtag("kotlin"), result.route)
  }

  @Ignore("SearchQuery destination (with q= extraction) removed in M3 Expressive rebuild; search links now route to the bare search tab — 2026-06-10, N12")
  @Test
  fun `bsky app search URL resolves to SearchQuery`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("https://bsky.app/search?q=hello+world"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // val dest = (result as DeepLinkResult.Navigate).destination
    // assertTrue(dest is NavigationDestination.SearchQuery)
    // assertEquals("hello world", (dest as NavigationDestination.SearchQuery).query)
  }

  @Test
  fun `bsky app search URL routes to search tab`() {
    val result = resolve("https://bsky.app/search?q=hello+world")
    assertEquals(Routes.search(q = "hello world"), result.route)
  }

  @Test
  fun `bsky app search URL without query param routes to search tab`() {
    val result = resolve("https://bsky.app/search")
    assertEquals(Routes.SEARCH, result.route)
  }

  @Test
  fun `bsky app notifications URL routes to notifications tab`() {
    val result = resolve("https://bsky.app/notifications")
    assertEquals(Routes.NOTIFICATIONS, result.route)
  }

  @Test
  fun `bsky app messages URL routes to chats tab`() {
    val result = resolve("https://bsky.app/messages")
    assertEquals(Routes.CHATS, result.route)
  }

  // -----------------------------------------------------------------------
  // Custom scheme: blue.catbird://
  // -----------------------------------------------------------------------

  @Test
  fun `custom scheme oauth callback is rejected`() {
    val uri = "blue.catbird://oauth/callback?code=${"A".repeat(43)}"
    assertUnhandled(resolve(uri))
  }

  @Test
  fun `catbird conversation URI routes to conversation detail`() {
    val result = resolve("blue.catbird://conversation/conv-123")
    assertEquals(Routes.conversationDetail("conv-123"), result.route)
  }

  @Test
  fun `catbird conversation URI without id is unhandled`() {
    // Pre-rebuild behavior: fell back to the Chat tab. The rebuilt
    // DeepLinkHandler returns an empty result for a conversation link
    // with no id.
    val result = resolve("blue.catbird://conversation")
    assertUnhandled(result)
  }

  @Test
  fun `catbird profile URI routes to profile`() {
    val result = resolve("blue.catbird://profile/did:plc:abc123")
    assertEquals(Routes.profile("did:plc:abc123"), result.route)
  }

  @Ignore("E2ECommand parsing (blue.catbird://e2e/...) is not implemented in the rebuilt DeepLinkHandler; the E2E URL-scheme harness has no Android entry point yet — 2026-06-10, N12")
  @Test
  fun `catbird e2e command resolves to E2ECommand`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("blue.catbird://e2e/send_message?to=bob&text=hello"))
    // assertTrue(result is DeepLinkResult.E2ECommand)
    // val cmd = result as DeepLinkResult.E2ECommand
    // assertEquals("send_message", cmd.command)
    // assertEquals("bob", cmd.params["to"])
    // assertEquals("hello", cmd.params["text"])
  }

  // -----------------------------------------------------------------------
  // HTTPS OAuth callback
  // -----------------------------------------------------------------------

  @Test
  fun `https oauth callback with legacy state is rejected`() {
    val uri = "https://catbird.blue/oauth/callback?code=abc&state=xyz"
    assertUnhandled(resolve(uri))
  }

  // -----------------------------------------------------------------------
  // Edge cases
  // -----------------------------------------------------------------------

  @Test
  fun `unknown scheme is unhandled`() {
    assertUnhandled(resolve("ftp://example.com/file.txt"))
  }

  @Test
  fun `unknown bsky app path is unhandled`() {
    assertUnhandled(resolve("https://bsky.app/unknown/path"))
  }

  @Test
  fun `non-bsky host is unhandled`() {
    assertUnhandled(resolve("https://example.com/profile/alice"))
  }

  @Test
  fun `bsky app profile with short path is unhandled`() {
    assertUnhandled(resolve("https://bsky.app/profile"))
  }

  @Test
  fun `catbird unknown host is unhandled`() {
    assertUnhandled(resolve("blue.catbird://unknown/thing"))
  }

  @Test
  fun `profile URL with encoded characters decodes the handle segment`() {
    // android.net.Uri.getPathSegments returns decoded segments, so the
    // rebuilt handler builds the route from the decoded handle.
    val result = resolve("https://bsky.app/profile/user%40example.com")
    assertEquals(Routes.profile("user@example.com"), result.route)
  }

  @Ignore("http:// support removed in M3 Expressive rebuild; the rebuilt DeepLinkHandler matches bsky.app links on https only (App Links are https-only) — 2026-06-10, N12")
  @Test
  fun `http scheme also resolves bsky app links`() {
    // Original assertions (pre-rebuild DeepLinkResolver):
    // val result = DeepLinkResolver.resolve(Uri.parse("http://bsky.app/profile/alice.bsky.social"))
    // assertTrue(result is DeepLinkResult.Navigate)
    // assertTrue((result as DeepLinkResult.Navigate).destination is NavigationDestination.ProfileDetail)
  }

  @Test
  fun `hashtag URL without tag routes to search tab`() {
    // Pre-rebuild behavior: DeepLinkResult.Unknown. The rebuilt handler
    // routes any /hashtag path to the search tab regardless of tag.
    val result = resolve("https://bsky.app/hashtag")
    assertEquals(Routes.SEARCH, result.route)
  }

  // -----------------------------------------------------------------------
  // Intent Extra Notification Routing
  // -----------------------------------------------------------------------

  @Test
  fun `unauthenticated intent with conversationId extra is rejected`() {
    val intent = android.content.Intent().apply {
      putExtra("conversationId", "mls-convo-123")
      putExtra("is_bsky", false)
    }
    val result = DeepLinkHandler.parse(intent)
    assertNull(result.route)
  }

  @Test
  fun `authenticated intent with MLS conversationId routes to conversation detail`() {
    val intent = blue.catbird.navigation.InternalNotificationIntentAuth.attachToken(
      android.content.Intent().apply {
        putExtra("conversationId", "mls-convo-123")
        putExtra("is_bsky", false)
      },
    )
    val result = DeepLinkHandler.parse(intent)
    assertEquals(Routes.conversationDetail("mls-convo-123"), result.route)
  }

  @Test
  fun `authenticated intent with Bluesky conversationId routes to bsky conversation detail`() {
    val intent = blue.catbird.navigation.InternalNotificationIntentAuth.attachToken(
      android.content.Intent().apply {
        putExtra("conversationId", "bsky-convo-456")
        putExtra("is_bsky", true)
      },
    )
    val result = DeepLinkHandler.parse(intent)
    assertEquals(Routes.bskyConversation("bsky-convo-456"), result.route)
  }

  @Test
  fun `authenticated intent with convo_id alias routes properly`() {
    val intent = blue.catbird.navigation.InternalNotificationIntentAuth.attachToken(
      android.content.Intent().apply {
        putExtra("convo_id", "mls-alias-789")
      },
    )
    val result = DeepLinkHandler.parse(intent)
    assertEquals(Routes.conversationDetail("mls-alias-789"), result.route)
  }
}
