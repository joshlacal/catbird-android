package blue.catbird.ui.navigation

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowSizeClass
import blue.catbird.feature.chat.SelectedConversation
import blue.catbird.navigation.Routes
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.ui.calculateAdaptiveNavigationSuiteType
import blue.catbird.ui.calculateEffectiveNavigationSuiteType
import blue.catbird.ui.isFullScreenDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveNavigationTest {

    @Test
    fun `top level destinations are configured for adaptive navigation suite`() {
        assertEquals(5, TopLevelDestination.entries.size)
        TopLevelDestination.entries.forEach { destination ->
            assertNotNull(destination.route)
            assertNotNull(destination.label)
            assertNotNull(destination.selectedIcon)
            assertNotNull(destination.unselectedIcon)
        }
    }

    @Test
    fun `selected conversation models preserve MLS and Bluesky IDs`() {
        val mls = SelectedConversation.Mls("mls-convo-101")
        val bsky = SelectedConversation.Bluesky("bsky-convo-202")

        assertEquals("mls-convo-101", mls.conversationId)
        assertEquals("bsky-convo-202", bsky.convoId)
    }

    @Test
    fun `conversation routes format correctly for adaptive navigation`() {
        assertEquals("conversation/c1", Routes.conversationDetail("c1"))
        assertEquals("bsky_conversation/b1", Routes.bskyConversation("b1"))
    }

    @Test
    fun `window width size classes identify expanded tablets`() {
        assertTrue(WindowSizeClass(1024, 768).isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))
        assertFalse(WindowSizeClass(700, 900).isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))
        assertTrue(WindowSizeClass(700, 900).isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
        assertFalse(WindowSizeClass(360, 800).isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
    }

    @Test
    fun `selected conversation equality and hashcode are consistent`() {
        val mls1 = SelectedConversation.Mls("conv-1")
        val mls2 = SelectedConversation.Mls("conv-1")
        val bsky1 = SelectedConversation.Bluesky("conv-1")

        assertEquals(mls1, mls2)
        assertTrue(mls1 != bsky1)
        assertEquals(mls1.hashCode(), mls2.hashCode())
    }

    // --- Feature 1: Adaptive Navigation Suite Type Tests ---

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationBar for standard compact portrait phone`() {
        // e.g. Pixel 8: 412dp x 915dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationBar, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationBar for small compact phone`() {
        // e.g. Small phone: 360dp x 640dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(360, 640),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationBar, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationBar at compact upper boundary`() {
        // Upper boundary: 599dp (right below Medium 600dp threshold)
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(599, 800),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationBar, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationRail at medium lower boundary`() {
        // Medium lower boundary: 600dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(600, 900),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationRail for medium viewport`() {
        // e.g. Foldable unfolded in portrait or small 7-inch tablet: 700dp x 800dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(700, 800),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationRail at medium upper boundary`() {
        // Medium upper boundary: 839dp (right below Expanded 840dp threshold)
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(839, 900),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationDrawer at expanded lower boundary on tablet`() {
        // Expanded lower boundary: 840dp x 900dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(840, 900),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationDrawer, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationDrawer on large tablet landscape`() {
        // 10-inch to 12-inch tablet landscape: 1024dp x 768dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(1024, 768),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationDrawer, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationDrawer on extra-large tablet`() {
        // Large desktop or 13-inch tablet: 1200dp x 800dp
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(1200, 800),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationDrawer, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType demotes expanded tablet to NavigationRail in tabletop posture`() {
        // Foldable in tabletop posture: 840dp width with horizontal hinge / tabletop = true
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(840, 900),
            windowPosture = Posture(isTabletop = true),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType demotes medium device to NavigationRail in tabletop posture`() {
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(600, 900),
            windowPosture = Posture(isTabletop = true),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationRail for landscape phone with compact height`() {
        // Landscape phone with wide screen: 915dp width but compact height 412dp (< 480dp)
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(915, 412),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    @Test
    fun `calculateAdaptiveNavigationSuiteType returns NavigationRail for medium landscape phone`() {
        // Medium landscape phone: 732dp width x 392dp height
        val info = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(732, 392),
            windowPosture = Posture(isTabletop = false),
        )
        val type = calculateAdaptiveNavigationSuiteType(info)
        assertEquals(NavigationSuiteType.NavigationRail, type)
    }

    // --- Feature 2: Full-Screen Destination & Navigation Suite Suppression Tests ---

    @Test
    fun `isFullScreenDestination returns true for all full-screen base routes`() {
        assertTrue(isFullScreenDestination(Routes.LOGIN))
        assertTrue(isFullScreenDestination(Routes.ONBOARDING))
        assertTrue(isFullScreenDestination(Routes.POST_COMPOSER))
        assertTrue(isFullScreenDestination("post_composer"))
        assertTrue(isFullScreenDestination(Routes.VIDEO_FEED))
        assertTrue(isFullScreenDestination("video_feed"))
        assertTrue(isFullScreenDestination(Routes.STARTER_PACK_WIZARD))
        assertTrue(isFullScreenDestination("starterpack/wizard"))
        assertTrue(isFullScreenDestination("image_viewer"))
        assertTrue(isFullScreenDestination("media_viewer"))
    }

    @Test
    fun `isFullScreenDestination returns true for parameterized full-screen routes`() {
        assertTrue(isFullScreenDestination("post_composer?replyToUri=at://did:plc:123/app.bsky.feed.post/456"))
        assertTrue(isFullScreenDestination("video_feed?feedUri=at://did:plc:123/app.bsky.feed.generator/video"))
        assertTrue(isFullScreenDestination("starterpack/wizard?editRkey=starter123&targetDid=did:plc:456"))
    }

    @Test
    fun `isFullScreenDestination returns false for standard tab and detail destinations`() {
        assertFalse(isFullScreenDestination(Routes.HOME))
        assertFalse(isFullScreenDestination(Routes.SEARCH))
        assertFalse(isFullScreenDestination(Routes.CHATS))
        assertFalse(isFullScreenDestination(Routes.NOTIFICATIONS))
        assertFalse(isFullScreenDestination(Routes.MY_PROFILE))
        assertFalse(isFullScreenDestination(Routes.PROFILE))
        assertFalse(isFullScreenDestination(Routes.THREAD))
        assertFalse(isFullScreenDestination("thread/at%3A%2F%2Fdid%3Aplc%3A123"))
        assertFalse(isFullScreenDestination(Routes.CONVERSATION_DETAIL))
        assertFalse(isFullScreenDestination("conversation/convo_999"))
        assertFalse(isFullScreenDestination(Routes.SETTINGS))
        assertFalse(isFullScreenDestination(null, isLightboxActive = false))
    }

    @Test
    fun `isFullScreenDestination returns true when lightbox is active regardless of route`() {
        assertTrue(isFullScreenDestination(Routes.HOME, isLightboxActive = true))
        assertTrue(isFullScreenDestination(Routes.SEARCH, isLightboxActive = true))
        assertTrue(isFullScreenDestination(Routes.THREAD, isLightboxActive = true))
        assertTrue(isFullScreenDestination(null, isLightboxActive = true))
    }

    @Test
    fun `calculateEffectiveNavigationSuiteType returns None when unauthenticated`() {
        val portraitPhone = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )
        val tablet = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(1024, 768),
            windowPosture = Posture(isTabletop = false),
        )

        assertEquals(
            NavigationSuiteType.None,
            calculateEffectiveNavigationSuiteType(portraitPhone, isAuthenticated = false, route = Routes.HOME),
        )
        assertEquals(
            NavigationSuiteType.None,
            calculateEffectiveNavigationSuiteType(tablet, isAuthenticated = false, route = Routes.HOME),
        )
    }

    @Test
    fun `calculateEffectiveNavigationSuiteType returns None on full-screen routes even when authenticated`() {
        val portraitPhone = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )

        val fullScreenRoutes = listOf(
            Routes.LOGIN,
            Routes.ONBOARDING,
            Routes.POST_COMPOSER,
            "post_composer?openGallery=true",
            Routes.VIDEO_FEED,
            "video_feed?authorDid=did:plc:123",
            Routes.STARTER_PACK_WIZARD,
            "starterpack/wizard?editRkey=pack1",
            "image_viewer",
            "media_viewer",
        )

        fullScreenRoutes.forEach { route ->
            val type = calculateEffectiveNavigationSuiteType(
                adaptiveInfo = portraitPhone,
                isAuthenticated = true,
                route = route,
                isLightboxActive = false,
            )
            assertEquals("Expected None for route: $route", NavigationSuiteType.None, type)
        }
    }

    @Test
    fun `calculateEffectiveNavigationSuiteType returns None when lightbox is active on Home route`() {
        val portraitPhone = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )

        val type = calculateEffectiveNavigationSuiteType(
            adaptiveInfo = portraitPhone,
            isAuthenticated = true,
            route = Routes.HOME,
            isLightboxActive = true,
        )
        assertEquals(NavigationSuiteType.None, type)
    }

    @Test
    fun `calculateEffectiveNavigationSuiteType restores adaptive layout type when lightbox closes`() {
        val portraitPhone = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )
        val mediumDevice = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(700, 800),
            windowPosture = Posture(isTabletop = false),
        )
        val tablet = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(1024, 768),
            windowPosture = Posture(isTabletop = false),
        )

        // When lightbox is inactive on Home route, returns standard adaptive layout type
        assertEquals(
            NavigationSuiteType.NavigationBar,
            calculateEffectiveNavigationSuiteType(portraitPhone, isAuthenticated = true, route = Routes.HOME, isLightboxActive = false),
        )
        assertEquals(
            NavigationSuiteType.NavigationRail,
            calculateEffectiveNavigationSuiteType(mediumDevice, isAuthenticated = true, route = Routes.HOME, isLightboxActive = false),
        )
        assertEquals(
            NavigationSuiteType.NavigationDrawer,
            calculateEffectiveNavigationSuiteType(tablet, isAuthenticated = true, route = Routes.HOME, isLightboxActive = false),
        )
    }

    @Test
    fun `calculateEffectiveNavigationSuiteType respects isFullScreenDestination boolean overload`() {
        val portraitPhone = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )
        val tablet = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(1024, 768),
            windowPosture = Posture(isTabletop = false),
        )

        assertEquals(
            NavigationSuiteType.None,
            calculateEffectiveNavigationSuiteType(portraitPhone, isFullScreenDestination = true),
        )
        assertEquals(
            NavigationSuiteType.None,
            calculateEffectiveNavigationSuiteType(tablet, isFullScreenDestination = true),
        )
        assertEquals(
            NavigationSuiteType.NavigationBar,
            calculateEffectiveNavigationSuiteType(portraitPhone, isFullScreenDestination = false),
        )
        assertEquals(
            NavigationSuiteType.NavigationDrawer,
            calculateEffectiveNavigationSuiteType(tablet, isFullScreenDestination = false),
        )
    }
}

