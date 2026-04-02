package blue.catbird.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [CatbirdNavigation] route generation, parameter encoding,
 * and navigation constants.
 */
class NavigationTest {

  // ── Constants ──────────────────────────────────────────────────────────

  @Test
  fun `START_DESTINATION is home_feed`() {
    assertEquals("home_feed", CatbirdNavigation.START_DESTINATION)
  }

  @Test
  fun `TopLevelDestination has five entries`() {
    assertEquals(5, TopLevelDestination.entries.size)
    val labels = TopLevelDestination.entries.map { it.label }
    assertTrue(labels.containsAll(listOf("Home", "Search", "Notifications", "Chat", "Profile")))
  }

  @Test
  fun `TAB_ROOT_ROUTES contains all tab root routes`() {
    val tabRoutes = CatbirdNavigation.TAB_ROOT_ROUTES
    assertTrue(tabRoutes.contains(CatbirdNavigation.HomeFeed.route))
    assertTrue(tabRoutes.contains(CatbirdNavigation.Search.route))
    assertTrue(tabRoutes.contains(CatbirdNavigation.Notifications.route))
    assertTrue(tabRoutes.contains(CatbirdNavigation.ConversationList.route))
    assertTrue(tabRoutes.contains(CatbirdNavigation.MyProfile.route))
    assertEquals(5, tabRoutes.size)
  }

  @Test
  fun `DETAIL_ROUTES does not include any tab root route`() {
    val detailRoutes = CatbirdNavigation.DETAIL_ROUTES
    for (tabRoute in CatbirdNavigation.TAB_ROOT_ROUTES) {
      assertFalse(
        "Detail routes should not contain tab root: $tabRoute",
        detailRoutes.contains(tabRoute)
      )
    }
  }

  @Test
  fun `DETAIL_ROUTES contains settings and conversation detail routes`() {
    val detailRoutes = CatbirdNavigation.DETAIL_ROUTES
    assertTrue(detailRoutes.contains(CatbirdNavigation.Settings.route))
    assertTrue(detailRoutes.contains(CatbirdNavigation.ConversationDetail.route))
    assertTrue(detailRoutes.contains(CatbirdNavigation.BlueskyConversation.route))
    assertTrue(detailRoutes.contains(CatbirdNavigation.PostDetail.route))
    assertTrue(detailRoutes.contains(CatbirdNavigation.ProfileDetail.route))
  }

  // ── Route creation ────────────────────────────────────────────────────

  @Test
  fun `ConversationDetail createRoute formats conversation ID`() {
    val route = CatbirdNavigation.ConversationDetail.createRoute("abc-123")
    assertEquals("conversation/abc-123", route)
  }

  @Test
  fun `PostDetail createRoute URL-encodes the URI`() {
    val uri = "at://did:plc:test/app.bsky.feed.post/abc123"
    val route = CatbirdNavigation.PostDetail.createRoute(uri)
    assertTrue(route.startsWith("post_detail/"))
    // Encoded URI should not contain raw ://
    assertFalse(route.substringAfter("post_detail/").contains("://"))
  }

  @Test
  fun `NewConversation createRoute without recipient omits query param`() {
    val route = CatbirdNavigation.NewConversation.createRoute()
    assertEquals("new_conversation", route)
  }

  @Test
  fun `NewConversation createRoute with recipient includes query param`() {
    val route = CatbirdNavigation.NewConversation.createRoute("did:plc:alice")
    assertEquals("new_conversation?recipientDid=did:plc:alice", route)
  }

  @Test
  fun `ProfileDetail createRoute encodes DID with colons`() {
    val did = "did:plc:abc123"
    val route = CatbirdNavigation.ProfileDetail.createRoute(did)
    assertTrue(route.startsWith("profile_detail/"))
    val encodedPart = route.substringAfter("profile_detail/")
    // Decoding should restore the original DID
    assertEquals(did, encodedPart.decodeRouteParam())
  }

  @Test
  fun `Report createRouteForPost includes subject type and encoded URI`() {
    val route = CatbirdNavigation.Report.createRouteForPost(
      uri = "at://did:plc:test/app.bsky.feed.post/1",
      cid = "bafyabc",
      title = "Spam post",
    )
    assertTrue(route.startsWith("report?"))
    assertTrue(route.contains("subjectType=post"))
    assertTrue(route.contains("subjectUri="))
    assertTrue(route.contains("subjectCid="))
    assertTrue(route.contains("previewTitle="))
  }

  @Test
  fun `Report createRouteForAccount includes DID and optional avatar`() {
    val route = CatbirdNavigation.Report.createRouteForAccount(
      did = "did:plc:spammer",
      title = "Spam account",
      avatarUrl = "https://cdn.bsky.app/avatar.jpg",
    )
    assertTrue(route.contains("subjectType=account"))
    assertTrue(route.contains("subjectDid="))
    assertTrue(route.contains("previewTitle="))
    assertTrue(route.contains("previewAvatar="))
  }

  // ── Encoding helpers ──────────────────────────────────────────────────

  @Test
  fun `encodeRouteParam and decodeRouteParam are inverse operations`() {
    val original = "at://did:plc:test/app.bsky.feed.post/3k5q abc?x=1&y=2"
    val encoded = original.encodeRouteParam()
    val decoded = encoded.decodeRouteParam()
    assertEquals(original, decoded)
  }

  @Test
  fun `encodeRouteParam handles special characters`() {
    val special = "hello world/path?query=value&other=123#fragment"
    val encoded = special.encodeRouteParam()
    assertFalse(encoded.contains(" "))
    assertFalse(encoded.contains("/"))
    assertFalse(encoded.contains("?"))
    assertFalse(encoded.contains("&"))
    assertEquals(special, encoded.decodeRouteParam())
  }

  // ── Composer routes ───────────────────────────────────────────────────

  @Test
  fun `PostComposer createRoute produces bare route`() {
    assertEquals("post_composer", CatbirdNavigation.PostComposer.createRoute())
  }

  @Test
  fun `PostComposer createReplyRoute includes all reply params`() {
    val route = CatbirdNavigation.PostComposer.createReplyRoute(
      parentUri = "at://did:plc:a/app.bsky.feed.post/p1",
      parentCid = "cid1",
      rootUri = "at://did:plc:a/app.bsky.feed.post/r1",
      rootCid = "cidR",
      authorHandle = "alice.bsky.social",
      parentText = "original post",
    )
    assertTrue(route.startsWith("post_composer?"))
    assertTrue(route.contains("replyUri="))
    assertTrue(route.contains("replyCid="))
    assertTrue(route.contains("replyRootUri="))
    assertTrue(route.contains("replyRootCid="))
    assertTrue(route.contains("replyAuthor="))
    assertTrue(route.contains("replyText="))
  }

  @Test
  fun `PostComposer createQuoteRoute includes quote params`() {
    val route = CatbirdNavigation.PostComposer.createQuoteRoute(
      uri = "at://did:plc:b/app.bsky.feed.post/q1",
      cid = "cidQ",
      authorHandle = "bob.bsky.social",
    )
    assertTrue(route.startsWith("post_composer?"))
    assertTrue(route.contains("quoteUri="))
    assertTrue(route.contains("quoteCid="))
    assertTrue(route.contains("quoteAuthor="))
    // No quoteText when blank
    assertFalse(route.contains("quoteText="))
  }

  // ── Media viewer routes ───────────────────────────────────────────────

  @Test
  fun `FullscreenImageViewer createRoute formats image index`() {
    assertEquals("fullscreen_image/0", CatbirdNavigation.FullscreenImageViewer.createRoute(0))
    assertEquals("fullscreen_image/3", CatbirdNavigation.FullscreenImageViewer.createRoute(3))
  }

  @Test
  fun `VideoPlayer createRoute encodes video URL`() {
    val url = "https://video.bsky.app/watch/did:plc:a/bafyabc/playlist.m3u8"
    val route = CatbirdNavigation.VideoPlayer.createRoute(url)
    assertTrue(route.startsWith("video_player/"))
    val decoded = route.substringAfter("video_player/").decodeRouteParam()
    assertEquals(url, decoded)
  }

  // ── Legacy routes ─────────────────────────────────────────────────────

  @Test
  fun `Legacy Profile createRoute with DID includes query param`() {
    assertEquals("profile?did=did:plc:test", CatbirdNavigation.Profile.createRoute("did:plc:test"))
  }

  @Test
  fun `Legacy Profile createRoute without DID produces bare route`() {
    assertEquals("profile", CatbirdNavigation.Profile.createRoute(null))
  }
}
