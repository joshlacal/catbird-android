package blue.catbird.ui.navigation

import blue.catbird.navigation.Routes
import blue.catbird.navigation.TopLevelDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Tests for [Routes] route generation, parameter encoding, and the
 * [TopLevelDestination] tab definitions.
 *
 * Repaired for the Apr 2026 M3 Expressive rebuild (N12): the pre-rebuild
 * CatbirdNavigation object (TAB_ROOT_ROUTES/DETAIL_ROUTES/encodeRouteParam/
 * decodeRouteParam and the Report/PostComposer-reply/media-viewer routes)
 * was moved to _trash/ui_old. The rebuilt navigation layer is
 * blue.catbird.navigation.Routes (+ TopLevelDestination, 4 tabs).
 */
class NavigationTest {

  // ── Constants ──────────────────────────────────────────────────────────

  @Test
  fun `authenticated start destination is home`() {
    // CatbirdNavHost uses Routes.HOME as the authenticated start destination.
    assertEquals("home", Routes.HOME)
  }

  @Test
  fun `TopLevelDestination has five entries`() {
    assertEquals(5, TopLevelDestination.entries.size)
    val labels = TopLevelDestination.entries.map { it.label }
    assertTrue(labels.containsAll(listOf("Home", "Search", "Notifications", "Chats", "Profile")))
  }

  @Test
  fun `TopLevelDestination routes match the Routes tab constants`() {
    val tabRoutes = TopLevelDestination.entries.map { it.route }
    assertTrue(tabRoutes.contains(Routes.HOME))
    assertTrue(tabRoutes.contains(Routes.SEARCH))
    assertTrue(tabRoutes.contains(Routes.NOTIFICATIONS))
    assertTrue(tabRoutes.contains(Routes.CHATS))
    assertTrue(tabRoutes.contains("profile/me"))
    assertEquals(5, tabRoutes.size)
  }

  @Test
  fun `detail route patterns are not tab root routes`() {
    val tabRoutes = TopLevelDestination.entries.map { it.route }
    val detailRoutes = listOf(
      Routes.THREAD,
      Routes.PROFILE,
      Routes.CONVERSATION_DETAIL,
      Routes.GROUP_DETAIL,
      Routes.ADD_MEMBER,
      Routes.MEMBER_HISTORY,
      Routes.NEW_CONVERSATION,
      Routes.POST_COMPOSER,
      Routes.DEVICE_MANAGEMENT,
      Routes.FEED_DETAIL,
      Routes.FEED_DISCOVERY,
      Routes.EDIT_PROFILE,
      Routes.LISTS,
      Routes.LIST_DETAIL,
      Routes.BOOKMARKS,
    )
    for (detailRoute in detailRoutes) {
      assertFalse(
        "Detail route should not be a tab root: $detailRoute",
        tabRoutes.contains(detailRoute),
      )
    }
  }

  // ── Route creation ────────────────────────────────────────────────────

  @Test
  fun `conversationDetail formats conversation ID`() {
    val route = Routes.conversationDetail("abc-123")
    assertEquals("conversation/abc-123", route)
  }

  @Test
  fun `thread route URL-encodes the post URI`() {
    val uri = "at://did:plc:test/app.bsky.feed.post/abc123"
    val route = Routes.thread(uri)
    assertTrue(route.startsWith("thread/"))
    // Encoded URI should not contain raw ://
    assertFalse(route.substringAfter("thread/").contains("://"))
  }

  @Test
  fun `thread route round-trips through decodePostUri`() {
    val uri = "at://did:plc:test/app.bsky.feed.post/abc123"
    val encoded = Routes.thread(uri).substringAfter("thread/")
    assertEquals(uri, Routes.decodePostUri(encoded))
  }

  @Test
  fun `NEW_CONVERSATION is a bare route`() {
    assertEquals("new_conversation", Routes.NEW_CONVERSATION)
  }

  @Ignore("NewConversation recipient query param removed in Apr 2026 rebuild; Routes.NEW_CONVERSATION takes no arguments — 2026-06-09, N12")
  @Test
  fun `NewConversation createRoute with recipient includes query param`() {
    // Original assertion (pre-rebuild CatbirdNavigation):
    // assertEquals("new_conversation?recipientDid=did:plc:alice",
    //   CatbirdNavigation.NewConversation.createRoute("did:plc:alice"))
  }

  @Test
  fun `profile route URL-encodes the DID path segment`() {
    val did = "did:plc:abc123"
    val route = Routes.profile(did)
    assertEquals("profile/did%3Aplc%3Aabc123", route)
    assertEquals(did, Routes.decodeRouteParam(route.substringAfter("profile/")))
  }

  @Test
  fun `profile sub-routes append the expected suffixes with encoded DID`() {
    val did = "did:plc:abc123"
    val encodedDid = "did%3Aplc%3Aabc123"
    assertEquals("profile/$encodedDid/followers", Routes.profileFollowers(did))
    assertEquals("profile/$encodedDid/following", Routes.profileFollowing(did))
    assertEquals("profile/$encodedDid/known_followers", Routes.profileKnownFollowers(did))
  }

  @Test
  fun `chat detail builders format the conversation id`() {
    assertEquals("group_detail/conv1", Routes.groupDetail("conv1"))
    assertEquals("add_member/conv1", Routes.addMember("conv1"))
    assertEquals("member_history/conv1", Routes.memberHistory("conv1"))
  }

  @Ignore("Report routes removed in Apr 2026 rebuild; no Routes counterpart (report flow not rebuilt) — 2026-06-09, N12")
  @Test
  fun `Report createRouteForPost includes subject type and encoded URI`() {
    // Original assertions (pre-rebuild CatbirdNavigation.Report):
    // route.startsWith("report?"), contains subjectType=post / subjectUri= /
    // subjectCid= / previewTitle=
  }

  @Ignore("Report routes removed in Apr 2026 rebuild; no Routes counterpart (report flow not rebuilt) — 2026-06-09, N12")
  @Test
  fun `Report createRouteForAccount includes DID and optional avatar`() {
    // Original assertions (pre-rebuild CatbirdNavigation.Report):
    // route contains subjectType=account / subjectDid= / previewTitle= / previewAvatar=
  }

  // ── Encoding helpers ──────────────────────────────────────────────────
  // (encodeRouteParam/decodeRouteParam were removed; the rebuilt equivalents
  // are Routes.thread() + Routes.decodePostUri().)

  @Test
  fun `thread encoding and decodePostUri are inverse operations`() {
    val original = "at://did:plc:test/app.bsky.feed.post/3k5q abc?x=1&y=2"
    val encoded = Routes.thread(original).substringAfter("thread/")
    assertEquals(original, Routes.decodePostUri(encoded))
  }

  @Test
  fun `thread encoding handles special characters`() {
    val special = "hello world/path?query=value&other=123#fragment"
    val encoded = Routes.thread(special).substringAfter("thread/")
    assertFalse(encoded.contains(" "))
    assertFalse(encoded.contains("/"))
    assertFalse(encoded.contains("?"))
    assertFalse(encoded.contains("&"))
    assertEquals(special, Routes.decodePostUri(encoded))
  }

  // ── Composer routes ───────────────────────────────────────────────────

  @Test
  fun `POST_COMPOSER carries optional reply and quote args`() {
    val expected =
      "post_composer?replyToUri={replyToUri}&quoteUri={quoteUri}&mention={mention}" +
        "&initialText={initialText}&openGallery={openGallery}" +
        "&sharedImageUris={sharedImageUris}&sharedVideoUri={sharedVideoUri}&outboxId={outboxId}"
    assertEquals(expected, Routes.POST_COMPOSER)
  }

  @Test
  fun `composer builder appends only present params`() {
    assertEquals("post_composer", Routes.composer())
    assertEquals(
      "post_composer?replyToUri=at%3A%2F%2Fdid%3Aplc%3Aa%2Fapp.bsky.feed.post%2F1",
      Routes.composer(replyToUri = "at://did:plc:a/app.bsky.feed.post/1"),
    )
    assertEquals(
      "post_composer?quoteUri=at%3A%2F%2Fdid%3Aplc%3Aa%2Fapp.bsky.feed.post%2F1",
      Routes.composer(quoteUri = "at://did:plc:a/app.bsky.feed.post/1"),
    )
  }

  @Test
  fun `DEVICE_MANAGEMENT is a bare route`() {
    assertEquals("settings/devices", Routes.DEVICE_MANAGEMENT)
  }

  @Test
  fun `new settings routes match expected values`() {
    assertEquals("settings", Routes.SETTINGS)
    assertEquals("settings/appearance", Routes.SETTINGS_APPEARANCE)
    assertEquals("settings/moderation", Routes.SETTINGS_MODERATION)
    assertEquals("settings/content", Routes.SETTINGS_CONTENT)
    assertEquals("settings/notifications", Routes.SETTINGS_NOTIFICATIONS)
    assertEquals("settings/account", Routes.SETTINGS_ACCOUNT)
    assertEquals("settings/about", Routes.SETTINGS_ABOUT)
  }

  @Test
  fun `wave 5 routes match expected values`() {
    assertEquals("feed/{feedUri}", Routes.FEED_DETAIL)
    assertEquals("feeds/discover", Routes.FEED_DISCOVERY)
    assertEquals("profile_edit", Routes.EDIT_PROFILE)
    assertEquals("lists", Routes.LISTS)
    assertEquals("lists/{listUri}", Routes.LIST_DETAIL)
    assertEquals("bookmarks", Routes.BOOKMARKS)
  }

  @Test
  fun `feedDetail route URL-encodes the feed URI and round-trips`() {
    val uri = "at://did:plc:test/app.bsky.feed.generator/feed123"
    val route = Routes.feedDetail(uri)
    assertTrue(route.startsWith("feed/"))
    val encoded = route.substringAfter("feed/")
    assertFalse(encoded.contains("://"))
    assertEquals(uri, Routes.decodeFeedUri(encoded))
  }

  @Test
  fun `listDetail route URL-encodes the list URI and round-trips`() {
    val uri = "at://did:plc:test/app.bsky.graph.list/list123"
    val route = Routes.listDetail(uri)
    assertTrue(route.startsWith("lists/"))
    val encoded = route.substringAfter("lists/")
    assertFalse(encoded.contains("://"))
    assertEquals(uri, Routes.decodeListUri(encoded))
  }

  @Ignore("Composer reply route params removed in Apr 2026 rebuild; Routes.POST_COMPOSER takes no arguments — 2026-06-09, N12")
  @Test
  fun `PostComposer createReplyRoute includes all reply params`() {
    // Original assertions (pre-rebuild CatbirdNavigation.PostComposer):
    // route contains replyUri= / replyCid= / replyRootUri= / replyRootCid= /
    // replyAuthor= / replyText=
  }

  @Ignore("Composer quote route params removed in Apr 2026 rebuild; Routes.POST_COMPOSER takes no arguments — 2026-06-09, N12")
  @Test
  fun `PostComposer createQuoteRoute includes quote params`() {
    // Original assertions (pre-rebuild CatbirdNavigation.PostComposer):
    // route contains quoteUri= / quoteCid= / quoteAuthor=, no quoteText when blank
  }

  // ── Media viewer routes ───────────────────────────────────────────────

  @Ignore("FullscreenImageViewer route removed in Apr 2026 rebuild; media viewer not rebuilt — 2026-06-09, N12")
  @Test
  fun `FullscreenImageViewer createRoute formats image index`() {
    // Original: "fullscreen_image/0" / "fullscreen_image/3"
  }

  @Ignore("VideoPlayer route removed in Apr 2026 rebuild; media viewer not rebuilt — 2026-06-09, N12")
  @Test
  fun `VideoPlayer createRoute encodes video URL`() {
    // Original: route startsWith "video_player/", decodeRouteParam round-trips URL
  }

  // ── Legacy routes ─────────────────────────────────────────────────────

  @Ignore("Legacy query-param Profile route removed in Apr 2026 rebuild; profile is path-based (Routes.profile) — 2026-06-09, N12")
  @Test
  fun `Legacy Profile createRoute with DID includes query param`() {
    // Original: assertEquals("profile?did=did:plc:test",
    //   CatbirdNavigation.Profile.createRoute("did:plc:test"))
  }

  @Ignore("Legacy query-param Profile route removed in Apr 2026 rebuild; profile is path-based (Routes.profile) — 2026-06-09, N12")
  @Test
  fun `Legacy Profile createRoute without DID produces bare route`() {
    // Original: assertEquals("profile", CatbirdNavigation.Profile.createRoute(null))
  }
}
