package blue.catbird.ui.navigation

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.window.core.layout.WindowHeightSizeClass
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.WindowWidthSizeClass
import blue.catbird.navigation.Routes
import blue.catbird.ui.calculateEffectiveNavigationSuiteType
import blue.catbird.ui.isFullScreenDestination
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Adversarial empirical test suite for Milestone 4:
 * Media Route & Lightbox Navigation Suppression.
 *
 * Verifies:
 * 1. [LightboxController.current] state directly drives navigation suppression to [NavigationSuiteType.None].
 * 2. Closing the lightbox dynamically restores the correct adaptive layout type across phone, tablet, and foldable devices.
 * 3. Empty lightbox requests do NOT suppress navigation.
 * 4. Full-screen media routes (video feed, image viewer, starter pack wizard, post composer)
 *    completely suppress navigation across all adaptive screen profiles.
 * 5. Route transitions occurring while the lightbox is active remain suppressed.
 * 6. Compose UI semantic tree verification: bottom bar is genuinely omitted from the UI node hierarchy.
 * 7. Stress test: rapid open/close toggling maintains deterministic synchronization.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w412dp-h915dp-xxhdpi")
class MediaAndRouteSuppressionAdversarialTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val phonePortrait = WindowAdaptiveInfo(
        windowSizeClass = WindowSizeClass(412, 915),
        windowPosture = Posture(isTabletop = false),
    )

    private val phoneLandscape = WindowAdaptiveInfo(
        windowSizeClass = WindowSizeClass(915, 412),
        windowPosture = Posture(isTabletop = false),
    )

    private val foldableMedium = WindowAdaptiveInfo(
        windowSizeClass = WindowSizeClass(700, 800),
        windowPosture = Posture(isTabletop = false),
    )

    private val tabletExpanded = WindowAdaptiveInfo(
        windowSizeClass = WindowSizeClass(1024, 768),
        windowPosture = Posture(isTabletop = false),
    )

    private val sampleImage = LightboxImage(
        fullsizeUri = "https://cdn.bsky.app/img/full/test1.jpg",
        thumbUri = "https://cdn.bsky.app/img/thumb/test1.jpg",
        alt = "Sample test image",
        aspectRatio = Pair(16, 9),
    )

    // =========================================================================
    // 1. LightboxController Dynamic Suppression & Restoration
    // =========================================================================

    @Test
    fun test1_lightboxController_openAndClose_dynamicallySuppressesAndRestoresLayoutType() {
        val controller = LightboxController()
        assertNull("Initial controller state must be null", controller.current.value)

        // Baseline: With no active lightbox, standard adaptive navigation is resolved
        assertEquals(
            NavigationSuiteType.NavigationBar,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phonePortrait,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )
        assertEquals(
            NavigationSuiteType.NavigationRail,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = foldableMedium,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )
        assertEquals(
            NavigationSuiteType.NavigationDrawer,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = tabletExpanded,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )

        // Step 1: Open Lightbox
        val request = LightboxRequest(images = listOf(sampleImage), initialIndex = 0)
        controller.open(request)

        assertNotNull("Controller current must be non-null after open", controller.current.value)
        assertEquals(request, controller.current.value)

        // All adaptive profiles must resolve to NavigationSuiteType.None
        val profiles = listOf(
            "Phone Portrait" to phonePortrait,
            "Phone Landscape" to phoneLandscape,
            "Foldable Medium" to foldableMedium,
            "Tablet Expanded" to tabletExpanded,
        )

        profiles.forEach { (name, profile) ->
            val layout = calculateEffectiveNavigationSuiteType(
                adaptiveInfo = profile,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            )
            assertEquals(
                "Profile [$name] must suppress navigation when LightboxController.current != null",
                NavigationSuiteType.None,
                layout,
            )
        }

        // Step 2: Close Lightbox
        val closed = controller.close()
        assertTrue("close() should return true when lightbox was active", closed)
        assertNull("Controller current must be null after close", controller.current.value)

        // All adaptive profiles must cleanly restore their respective layout types
        assertEquals(
            NavigationSuiteType.NavigationBar,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phonePortrait,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )
        assertEquals(
            NavigationSuiteType.NavigationRail,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phoneLandscape,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )
        assertEquals(
            NavigationSuiteType.NavigationRail,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = foldableMedium,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )
        assertEquals(
            NavigationSuiteType.NavigationDrawer,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = tabletExpanded,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = controller.current.value != null,
            ),
        )
    }

    // =========================================================================
    // 2. LightboxController Adversarial Edge Cases
    // =========================================================================

    @Test
    fun test2_lightboxController_emptyRequestDoesNotSuppress_andIdempotency() {
        val controller = LightboxController()

        // Adversarial case: opening with empty image list must be ignored
        controller.open(LightboxRequest(emptyList(), 0))
        assertNull("Empty images request must not open lightbox", controller.current.value)

        val layout = calculateEffectiveNavigationSuiteType(
            adaptiveInfo = phonePortrait,
            isAuthenticated = true,
            route = Routes.HOME,
            isLightboxActive = controller.current.value != null,
        )
        assertEquals(
            "Empty lightbox request must not suppress navigation bar",
            NavigationSuiteType.NavigationBar,
            layout,
        )

        // Open with valid images
        val validRequest = LightboxRequest(listOf(sampleImage), 0)
        controller.open(validRequest)
        assertEquals(validRequest, controller.current.value)

        // Idempotency: second open call with different request while open is ignored
        val secondRequest = LightboxRequest(
            listOf(sampleImage.copy(fullsizeUri = "https://cdn.bsky.app/img/full/test2.jpg")),
            0,
        )
        controller.open(secondRequest)
        assertEquals("Subsequent open while active must be ignored", validRequest, controller.current.value)

        // Double close
        assertTrue(controller.close())
        assertFalse("Closing already closed controller must return false", controller.close())
        assertNull(controller.current.value)
    }

    // =========================================================================
    // 3. Full-Screen Media Route Variations Across Adaptive Form Factors
    // =========================================================================

    @Test
    fun test3_fullScreenMediaRoutes_suppressNavigationAcrossAllAdaptiveProfiles() {
        val profiles = listOf(
            "Phone Portrait" to phonePortrait,
            "Phone Landscape" to phoneLandscape,
            "Foldable Medium" to foldableMedium,
            "Tablet Expanded" to tabletExpanded,
        )

        val fullScreenRoutes = listOf(
            // Video feed routes
            Routes.VIDEO_FEED,
            Routes.videoFeed(),
            Routes.videoFeed(
                feedUri = "at://did:plc:test1/app.bsky.feed.generator/video",
                authorDid = "did:plc:author1",
                filter = "popular",
                startPostUri = "at://did:plc:test1/app.bsky.feed.post/123",
            ),
            "video_feed?authorDid=did:plc:author2",
            "video_feed?startPostUri=at%3A%2F%2Fdid%3Aplc%3Atest",
            "video_feed?filter=latest&feedUri=custom",

            // Post composer routes
            Routes.POST_COMPOSER,
            Routes.composer(),
            Routes.composer(
                replyToUri = "at://did:plc:test/app.bsky.feed.post/reply1",
                quoteUri = "at://did:plc:test/app.bsky.feed.post/quote1",
                mention = "alice.bsky.social",
                initialText = "Hello world!",
                openGallery = true,
            ),
            "post_composer?openGallery=true",
            "post_composer?initialText=Testing%20Composer",

            // Starter pack wizard routes
            Routes.STARTER_PACK_WIZARD,
            Routes.starterPackWizard(),
            Routes.starterPackWizard(editRkey = "pack123", targetDid = "did:plc:target1"),
            "starterpack/wizard?editRkey=pack_abc",
            "starterpack/wizard?targetDid=did:plc:target_xyz",

            // Image / Media viewer routes
            "image_viewer",
            "image_viewer?initialIndex=0",
            "image_viewer?uri=https%3A%2F%2Fcdn.bsky.app%2Fimg%2F1.jpg",
            "media_viewer",
            "media_viewer?id=media_123&type=video",

            // Auth / Onboarding
            Routes.LOGIN,
            Routes.ONBOARDING,
            "onboarding?step=2",
        )

        fullScreenRoutes.forEach { route ->
            assertTrue("isFullScreenDestination must be true for: $route", isFullScreenDestination(route))

            profiles.forEach { (profileName, adaptiveInfo) ->
                val layoutType = calculateEffectiveNavigationSuiteType(
                    adaptiveInfo = adaptiveInfo,
                    isAuthenticated = true,
                    route = route,
                    isLightboxActive = false,
                )
                assertEquals(
                    "Route [$route] on [$profileName] must suppress navigation suite to None",
                    NavigationSuiteType.None,
                    layoutType,
                )
            }
        }
    }

    // =========================================================================
    // 4. Standard Non-Media Routes Preserve Navigation
    // =========================================================================

    @Test
    fun test4_standardRoutes_preserveNavigationAcrossAllAdaptiveProfiles() {
        val standardRoutes = listOf(
            Routes.HOME,
            Routes.SEARCH,
            Routes.search(q = "catbird", tab = "posts"),
            Routes.CHATS,
            Routes.NOTIFICATIONS,
            Routes.MY_PROFILE,
            Routes.profile("did:plc:testuser"),
            Routes.profileFollowers("did:plc:testuser"),
            Routes.THREAD,
            Routes.thread("at://did:plc:test/app.bsky.feed.post/post1"),
            Routes.SETTINGS,
            Routes.SETTINGS_APPEARANCE,
            Routes.SETTINGS_MODERATION,
            Routes.FEED_DETAIL,
            Routes.feedDetail("at://did:plc:test/app.bsky.feed.generator/feed1"),
            Routes.BOOKMARKS,
        )

        standardRoutes.forEach { route ->
            assertFalse(
                "isFullScreenDestination must be false for standard route: $route",
                isFullScreenDestination(route, isLightboxActive = false),
            )

            // Phone Portrait -> NavigationBar
            assertEquals(
                "Route [$route] on Phone Portrait must resolve to NavigationBar",
                NavigationSuiteType.NavigationBar,
                calculateEffectiveNavigationSuiteType(phonePortrait, isAuthenticated = true, route = route),
            )

            // Phone Landscape -> NavigationRail
            assertEquals(
                "Route [$route] on Phone Landscape must resolve to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateEffectiveNavigationSuiteType(phoneLandscape, isAuthenticated = true, route = route),
            )

            // Foldable Medium -> NavigationRail
            assertEquals(
                "Route [$route] on Foldable Medium must resolve to NavigationRail",
                NavigationSuiteType.NavigationRail,
                calculateEffectiveNavigationSuiteType(foldableMedium, isAuthenticated = true, route = route),
            )

            // Tablet Expanded -> NavigationDrawer
            assertEquals(
                "Route [$route] on Tablet Expanded must resolve to NavigationDrawer",
                NavigationSuiteType.NavigationDrawer,
                calculateEffectiveNavigationSuiteType(tabletExpanded, isAuthenticated = true, route = route),
            )
        }
    }

    // =========================================================================
    // 5. Adversarial Route Transitions During Active Lightbox
    // =========================================================================

    @Test
    fun test5_adversarialRouteTransitionDuringActiveLightbox() {
        val controller = LightboxController()

        // Phase A: Open lightbox on Home
        controller.open(LightboxRequest(listOf(sampleImage), 0))
        assertTrue(controller.current.value != null)

        // Route transitions while lightbox is active (e.g. deep link or background navigation)
        val routeTransitions = listOf(
            Routes.HOME,
            Routes.SEARCH,
            Routes.CHATS,
            Routes.NOTIFICATIONS,
            Routes.thread("at://post"),
            Routes.SETTINGS,
        )

        routeTransitions.forEach { route ->
            val layout = calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phonePortrait,
                isAuthenticated = true,
                route = route,
                isLightboxActive = controller.current.value != null,
            )
            assertEquals(
                "Route transition to [$route] while lightbox is open must remain suppressed",
                NavigationSuiteType.None,
                layout,
            )
        }

        // Phase B: Lightbox closed while on full-screen route (e.g. video feed)
        // Layout must remain None even after lightbox closes!
        val videoRoute = Routes.videoFeed(authorDid = "did:plc:creator")
        val layoutDuringVideoAndLightbox = calculateEffectiveNavigationSuiteType(
            adaptiveInfo = phonePortrait,
            isAuthenticated = true,
            route = videoRoute,
            isLightboxActive = controller.current.value != null,
        )
        assertEquals(NavigationSuiteType.None, layoutDuringVideoAndLightbox)

        controller.close()
        assertNull(controller.current.value)

        val layoutAfterCloseOnVideo = calculateEffectiveNavigationSuiteType(
            adaptiveInfo = phonePortrait,
            isAuthenticated = true,
            route = videoRoute,
            isLightboxActive = controller.current.value != null,
        )
        assertEquals(
            "Closing lightbox on video feed route must still maintain NavigationSuiteType.None",
            NavigationSuiteType.None,
            layoutAfterCloseOnVideo,
        )

        // Phase C: Unauthenticated overrides everything
        assertEquals(
            NavigationSuiteType.None,
            calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phonePortrait,
                isAuthenticated = false,
                route = Routes.HOME,
                isLightboxActive = false,
            ),
        )
    }

    // =========================================================================
    // 6. Compose UI Semantic Tree Verification with LightboxController
    // =========================================================================

    @Test
    fun test6_composeUi_lightboxController_dynamicallyOmitsBottomBarFromSemanticTree() {
        val controller = LightboxController()
        var currentRoute by mutableStateOf(Routes.HOME)

        composeTestRule.setContent {
            val currentRequest by controller.current.collectAsState()
            val isLightboxActive = currentRequest != null

            val layoutType = calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phonePortrait,
                isAuthenticated = true,
                route = currentRoute,
                isLightboxActive = isLightboxActive,
            )

            NavigationSuiteScaffold(
                layoutType = layoutType,
                navigationSuiteItems = {
                    item(
                        selected = currentRoute == Routes.HOME,
                        onClick = { currentRoute = Routes.HOME },
                        icon = { Text("H") },
                        label = { Text("Home") },
                        modifier = Modifier.testTag("nav_item_home"),
                    )
                    item(
                        selected = currentRoute == Routes.SEARCH,
                        onClick = { currentRoute = Routes.SEARCH },
                        icon = { Text("S") },
                        label = { Text("Search") },
                        modifier = Modifier.testTag("nav_item_search"),
                    )
                },
            ) {
                Box(modifier = Modifier.fillMaxSize().testTag("scaffold_content")) {
                    Text("Content for $currentRoute")
                }
            }
        }

        // Phase 1: Initially closed on Home route -> Navigation bar tabs exist and are displayed
        composeTestRule.onNodeWithTag("nav_item_home").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_item_search").assertIsDisplayed()

        // Phase 2: Open Lightbox -> Navigation bar tabs are completely removed from the composition tree
        controller.open(LightboxRequest(listOf(sampleImage), 0))
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_item_home").assertDoesNotExist()
        composeTestRule.onNodeWithTag("nav_item_search").assertDoesNotExist()

        // Phase 3: Close Lightbox -> Navigation bar tabs are restored
        controller.close()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_item_home").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_item_search").assertIsDisplayed()

        // Phase 4: Navigate to Video Feed -> Navigation bar tabs are omitted
        currentRoute = Routes.videoFeed(authorDid = "did:plc:123")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_item_home").assertDoesNotExist()
        composeTestRule.onNodeWithTag("nav_item_search").assertDoesNotExist()

        // Phase 5: Navigate back to Home -> Navigation bar tabs reappear
        currentRoute = Routes.HOME
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_item_home").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_item_search").assertIsDisplayed()
    }

    // =========================================================================
    // 7. Rapid Open/Close Toggling Stress Test
    // =========================================================================

    @Test
    fun test7_rapidOpenCloseToggling_stressTest() {
        val controller = LightboxController()

        repeat(100) { iteration ->
            controller.open(LightboxRequest(listOf(sampleImage), 0))
            assertEquals(
                "Iteration $iteration: Layout must be None when open",
                NavigationSuiteType.None,
                calculateEffectiveNavigationSuiteType(
                    adaptiveInfo = phonePortrait,
                    isAuthenticated = true,
                    route = Routes.HOME,
                    isLightboxActive = controller.current.value != null,
                ),
            )

            controller.close()
            assertEquals(
                "Iteration $iteration: Layout must restore to NavigationBar when closed",
                NavigationSuiteType.NavigationBar,
                calculateEffectiveNavigationSuiteType(
                    adaptiveInfo = phonePortrait,
                    isAuthenticated = true,
                    route = Routes.HOME,
                    isLightboxActive = controller.current.value != null,
                ),
            )
        }
    }
}
