package blue.catbird.services.deeplink

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeepLinkResolverTest {

  // -----------------------------------------------------------------------
  // AT Protocol URIs
  // -----------------------------------------------------------------------

  @Test
  fun `at URI with DID resolves to PostDetail`() {
    val uri = Uri.parse("at://did:plc:abc123/app.bsky.feed.post/xyz789")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.PostDetail)
    assertEquals(
      "at://did:plc:abc123/app.bsky.feed.post/xyz789",
      (dest as NavigationDestination.PostDetail).atUri,
    )
  }

  @Test
  fun `at URI with handle resolves to PostDetail`() {
    val uri = Uri.parse("at://alice.bsky.social/app.bsky.feed.post/abc")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.PostDetail)
  }

  @Test
  fun `at URI for list resolves to ListFeed`() {
    val uri = Uri.parse("at://did:plc:abc/app.bsky.graph.list/mylist")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ListFeed)
  }

  @Test
  fun `at URI for feed generator resolves to ListFeed`() {
    val uri = Uri.parse("at://did:plc:abc/app.bsky.feed.generator/whats-hot")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ListFeed)
  }

  @Test
  fun `at URI for unknown collection is Unknown`() {
    val uri = Uri.parse("at://did:plc:abc/app.bsky.actor.profile/self")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }

  // -----------------------------------------------------------------------
  // bsky.app web URLs — profile paths
  // -----------------------------------------------------------------------

  @Test
  fun `bsky app profile URL resolves to ProfileDetail`() {
    val uri = Uri.parse("https://bsky.app/profile/alice.bsky.social")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ProfileDetail)
    assertEquals("alice.bsky.social", (dest as NavigationDestination.ProfileDetail).handleOrDid)
  }

  @Test
  fun `bsky app post URL resolves to ThreadView`() {
    val uri = Uri.parse("https://bsky.app/profile/alice.bsky.social/post/abc123")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ThreadView)
    assertEquals(
      "at://alice.bsky.social/app.bsky.feed.post/abc123",
      (dest as NavigationDestination.ThreadView).atUri,
    )
  }

  @Test
  fun `bsky app feed URL resolves to ListFeed`() {
    val uri = Uri.parse("https://bsky.app/profile/alice.bsky.social/feed/whats-hot")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ListFeed)
    assertEquals(
      "at://alice.bsky.social/app.bsky.feed.generator/whats-hot",
      (dest as NavigationDestination.ListFeed).atUri,
    )
  }

  @Test
  fun `bsky app lists URL resolves to ListDetail`() {
    val uri = Uri.parse("https://bsky.app/profile/alice.bsky.social/lists/mylist")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ListDetail)
    assertEquals(
      "at://alice.bsky.social/app.bsky.graph.list/mylist",
      (dest as NavigationDestination.ListDetail).atUri,
    )
  }

  // -----------------------------------------------------------------------
  // bsky.app web URLs — non-profile paths
  // -----------------------------------------------------------------------

  @Test
  fun `bsky app hashtag URL resolves to HashtagView`() {
    val uri = Uri.parse("https://bsky.app/hashtag/kotlin")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.HashtagView)
    assertEquals("kotlin", (dest as NavigationDestination.HashtagView).tag)
  }

  @Test
  fun `bsky app search URL resolves to SearchQuery`() {
    val uri = Uri.parse("https://bsky.app/search?q=hello+world")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.SearchQuery)
    assertEquals("hello world", (dest as NavigationDestination.SearchQuery).query)
  }

  @Test
  fun `bsky app search URL without query param resolves to empty SearchQuery`() {
    val uri = Uri.parse("https://bsky.app/search")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.SearchQuery)
    assertEquals("", (dest as NavigationDestination.SearchQuery).query)
  }

  @Test
  fun `bsky app notifications URL resolves to NotificationsTab`() {
    val uri = Uri.parse("https://bsky.app/notifications")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.NotificationsTab)
  }

  @Test
  fun `bsky app messages URL resolves to ChatTab`() {
    val uri = Uri.parse("https://bsky.app/messages")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ChatTab)
  }

  // -----------------------------------------------------------------------
  // Custom scheme: blue.catbird://
  // -----------------------------------------------------------------------

  @Test
  fun `catbird oauth callback resolves to OAuthCallback`() {
    val uri = Uri.parse("blue.catbird://oauth/callback?code=abc&state=xyz")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.OAuthCallback)
  }

  @Test
  fun `catbird conversation URI resolves to ConversationDetail`() {
    val uri = Uri.parse("blue.catbird://conversation/conv-123")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ConversationDetail)
    assertEquals("conv-123", (dest as NavigationDestination.ConversationDetail).conversationId)
  }

  @Test
  fun `catbird conversation URI without id resolves to ChatTab`() {
    val uri = Uri.parse("blue.catbird://conversation")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ChatTab)
  }

  @Test
  fun `catbird profile URI resolves to ProfileDetail`() {
    val uri = Uri.parse("blue.catbird://profile/did:plc:abc123")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ProfileDetail)
    assertEquals("did:plc:abc123", (dest as NavigationDestination.ProfileDetail).handleOrDid)
  }

  @Test
  fun `catbird e2e command resolves to E2ECommand`() {
    val uri = Uri.parse("blue.catbird://e2e/send_message?to=bob&text=hello")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.E2ECommand)
    val cmd = result as DeepLinkResult.E2ECommand
    assertEquals("send_message", cmd.command)
    assertEquals("bob", cmd.params["to"])
    assertEquals("hello", cmd.params["text"])
  }

  // -----------------------------------------------------------------------
  // HTTPS OAuth callback
  // -----------------------------------------------------------------------

  @Test
  fun `https oauth callback resolves to OAuthCallback`() {
    val uri = Uri.parse("https://catbird.blue/oauth/callback?code=abc&state=xyz")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.OAuthCallback)
  }

  // -----------------------------------------------------------------------
  // Edge cases
  // -----------------------------------------------------------------------

  @Test
  fun `unknown scheme is Unknown`() {
    val uri = Uri.parse("ftp://example.com/file.txt")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }

  @Test
  fun `unknown bsky app path is Unknown`() {
    val uri = Uri.parse("https://bsky.app/unknown/path")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }

  @Test
  fun `non-bsky host is Unknown`() {
    val uri = Uri.parse("https://example.com/profile/alice")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }

  @Test
  fun `bsky app profile with short path is Unknown`() {
    val uri = Uri.parse("https://bsky.app/profile")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }

  @Test
  fun `catbird unknown host is Unknown`() {
    val uri = Uri.parse("blue.catbird://unknown/thing")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }

  @Test
  fun `profile URL with encoded characters preserves encoding`() {
    val uri = Uri.parse("https://bsky.app/profile/user%40example.com")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ProfileDetail)
  }

  @Test
  fun `http scheme also resolves bsky app links`() {
    val uri = Uri.parse("http://bsky.app/profile/alice.bsky.social")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Navigate)
    val dest = (result as DeepLinkResult.Navigate).destination
    assertTrue(dest is NavigationDestination.ProfileDetail)
  }

  @Test
  fun `hashtag URL without tag is Unknown`() {
    val uri = Uri.parse("https://bsky.app/hashtag")
    val result = DeepLinkResolver.resolve(uri)
    assertTrue(result is DeepLinkResult.Unknown)
  }
}
