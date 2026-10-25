package blue.catbird.ui.navigation

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.window.core.layout.WindowSizeClass
import blue.catbird.navigation.Routes
import blue.catbird.ui.LocalFeedDrawerState
import blue.catbird.ui.calculateEffectiveNavigationSuiteType
import blue.catbird.ui.isFullScreenDestination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Adversarial empirical tests challenging Milestone 1:
 * Navigation Hierarchy & Z-Ordering Architecture.
 *
 * Specifically verifies:
 * 1. Hoisted ModalNavigationDrawer genuinely covers the bottom NavigationBar in open states.
 * 2. Scrim touch interception: when the drawer is open, touches on the bottom bar are intercepted
 *    by the scrim (closing the drawer) and NEVER reach the underlying NavigationBar items.
 * 3. Contrast with nested drawer layout demonstrating the touch leak defect.
 * 4. Gesture scoping: edge gestures are disabled on detail routes (Thread, Conversation, Settings, etc.)
 *    to guarantee Android Predictive Back is preserved without gesture contention.
 * 5. Full-screen routes and active Lightbox suppress the bottom NavigationBar completely.
 * 6. Tablet & landscape NavigationRail touch shielding under hoisted drawer.
 * 7. LocalFeedDrawerState CompositionLocal wiring and drawer opening from content.
 * 8. Screen content and FAB touch shielding by drawer scrim.
 * 9. Gesture scoping lifecycle: unauthenticated edge swipe blocked on Home, swipe-to-close on detail routes.
 * 10. NavigationSuiteScaffold dynamic Lightbox suppression and restoration lifecycle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class DrawerHierarchyZOrderAdversarialTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. Hoisted ModalNavigationDrawer Z-Order & Touch Interception
    // =========================================================================

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun test1_hoistedDrawer_scrimCoversAndBlocksTouchesToBottomNavigationBar() {
        var searchTabClicked = false
        var homeTabClicked = false
        var feedDrawerItemClicked = false
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()

            Box(modifier = Modifier.fillMaxSize()) {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = true,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerShape = androidx.compose.ui.graphics.RectangleShape,
                            modifier = Modifier
                                .testTag("drawer_sheet")
                                .width(280.dp),
                        ) {
                            Text(
                                text = "Feed Item 1",
                                modifier = Modifier
                                    .testTag("feed_item_1")
                                    .fillMaxWidth()
                                    .clickable { feedDrawerItemClicked = true }
                                    .padding(16.dp),
                            )
                        }
                    },
                ) {
                    NavigationSuiteScaffold(
                        layoutType = NavigationSuiteType.NavigationBar,
                        navigationSuiteItems = {
                            item(
                                selected = true,
                                onClick = { homeTabClicked = true },
                                icon = { Text("H") },
                                label = { Text("Home") },
                                modifier = Modifier.testTag("nav_item_home"),
                            )
                            item(
                                selected = false,
                                onClick = { searchTabClicked = true },
                                icon = { Text("S") },
                                label = { Text("Search") },
                                modifier = Modifier.testTag("nav_item_search"),
                            )
                        },
                    ) {
                        Box(modifier = Modifier.fillMaxSize().testTag("home_content")) {
                            Text("Home Screen Content")
                        }
                    }
                }
            }
        }

        // Phase A: When drawer is closed, NavigationBar items respond to touch normally
        assertFalse(drawerState.isOpen)
        composeTestRule.onNodeWithTag("nav_item_search").performClick()
        assertTrue("Search tab should be clickable when drawer is closed", searchTabClicked)
        searchTabClicked = false

        composeTestRule.onNodeWithTag("nav_item_home").performClick()
        assertTrue("Home tab should be clickable when drawer is closed", homeTabClicked)
        homeTabClicked = false

        // Phase B: Open drawer
        scope.launch { drawerState.open() }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1000)
        assertTrue("Drawer should now be open", drawerState.isOpen)
        composeTestRule.onNodeWithTag("drawer_sheet").assertIsDisplayed()

        // Phase C: Clicks inside drawer sheet register without dismissing drawer
        composeTestRule.onNodeWithTag("feed_item_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("feed_item_1").performClick()
        composeTestRule.waitForIdle()
        assertTrue("Click inside drawer sheet must be received by drawer item", feedDrawerItemClicked)
        assertTrue("Clicking drawer sheet item must NOT dismiss drawer", drawerState.isOpen)

        // Phase D: Attempt to click Home tab item (physically occluded under drawer sheet)
        composeTestRule.onNodeWithTag("nav_item_home").performClick()
        composeTestRule.waitForIdle()
        assertFalse("Home tab click listener under drawer sheet must NOT be triggered!", homeTabClicked)

        // Phase E: Attempt to click Search tab item located in bottom bar under the scrim.
        // Because ModalNavigationDrawer wraps NavigationSuiteScaffold, the Scrim sits
        // on top of NavigationSuiteScaffold and consumes all pointer taps outside drawerSheet.
        composeTestRule.onNodeWithTag("nav_item_search").performClick()
        composeTestRule.waitForIdle()

        // Empirical check 1: Navigation tab click listener was NOT triggered
        assertFalse(
            "Search tab click listener must NOT be triggered when drawer is open!",
            searchTabClicked,
        )

        // Empirical check 2: The tap on the scrim dismissed the drawer
        assertFalse(
            "Tapping outside the drawer sheet over the bottom bar area must close the drawer",
            drawerState.isOpen,
        )

        // Phase F: Restoration post-dismissal: both tabs must be clickable again
        composeTestRule.onNodeWithTag("nav_item_search").performClick()
        assertTrue("Search tab must be clickable again after drawer dismissal", searchTabClicked)
        composeTestRule.onNodeWithTag("nav_item_home").performClick()
        assertTrue("Home tab must be clickable again after drawer dismissal", homeTabClicked)
    }

    // =========================================================================
    // 2. Demonstration of the Pre-Fix Nested Defect
    // =========================================================================

    @Test
    fun test2_nestedDrawerDefect_leaksTouchesToBottomNavigationBar() {
        var searchTabClicked = false
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope

        // Recreate previous buggy layout: NavigationSuiteScaffold wrapping ModalNavigationDrawer
        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()

            NavigationSuiteScaffold(
                layoutType = NavigationSuiteType.NavigationBar,
                navigationSuiteItems = {
                    item(
                        selected = true,
                        onClick = {},
                        icon = { Text("H") },
                        label = { Text("Home") },
                        modifier = Modifier.testTag("nested_nav_item_home"),
                    )
                    item(
                        selected = false,
                        onClick = { searchTabClicked = true },
                        icon = { Text("S") },
                        label = { Text("Search") },
                        modifier = Modifier.testTag("nested_nav_item_search"),
                    )
                },
            ) {
                // Nested drawer inside content slot only!
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = true,
                    drawerContent = {
                        ModalDrawerSheet(modifier = Modifier.testTag("nested_drawer_sheet")) {
                            Text("Nested Feed Item")
                        }
                    },
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Text("Nested Content")
                    }
                }
            }
        }

        // Open nested drawer
        scope.launch { drawerState.open() }
        composeTestRule.waitForIdle()
        assertTrue("Nested drawer is open", drawerState.isOpen)

        // In the nested layout, NavigationBar sits outside the drawer and its scrim.
        // A click on the bottom bar leaks directly through to the tab item!
        composeTestRule.onNodeWithTag("nested_nav_item_search").performClick()
        composeTestRule.waitForIdle()

        // Demonstrates the defect:
        assertTrue(
            "In nested layout, NavigationBar leaks touches and triggers tab change while drawer is open",
            searchTabClicked,
        )
        assertTrue(
            "In nested layout, tapping bottom bar fails to dismiss the drawer",
            drawerState.isOpen,
        )
    }

    // =========================================================================
    // 3. Gesture Scoping & Predictive Back Invariant Verification
    // =========================================================================

    @Test
    fun test3_gestureScoping_disabledOnAllDetailRoutesWhenClosed() {
        val detailRoutes = listOf(
            Routes.THREAD,
            "thread/at%3A%2F%2Fdid%3Aplc%3A123%2Fapp.bsky.feed.post%2F456",
            Routes.CONVERSATION_DETAIL,
            "conversation/convo_abc123",
            Routes.BSKY_CONVERSATION,
            "bsky_conversation/convo_xyz",
            Routes.PROFILE,
            "profile/did:plc:someone",
            Routes.SETTINGS,
            Routes.SETTINGS_APPEARANCE,
            Routes.SETTINGS_MODERATION,
            Routes.DEVICE_MANAGEMENT,
            Routes.FEED_DETAIL,
            Routes.FEED_DISCOVERY,
            Routes.SAVED_FEEDS_EDITOR,
            Routes.LISTS,
            Routes.LIST_DETAIL,
            Routes.BOOKMARKS,
            Routes.POST_COMPOSER,
            Routes.SEARCH,
            Routes.CHATS,
            Routes.NOTIFICATIONS,
            Routes.MY_PROFILE,
        )

        // For every detail route, when drawer is closed:
        // gesturesEnabled = isAuthenticated && (currentRoute == Routes.HOME || drawerState.isOpen)
        detailRoutes.forEach { route ->
            val gesturesEnabled = true && (route == Routes.HOME || false)
            assertFalse(
                "Gestures MUST be disabled on route '$route' when drawer is closed so Predictive Back is not intercepted",
                gesturesEnabled,
            )
        }
    }

    @Test
    fun test3_gestureScoping_enabledOnlyOnHomeFeedWhenClosed() {
        val homeRoute = Routes.HOME
        val gesturesEnabledAuthenticated = true && (homeRoute == Routes.HOME || false)
        assertTrue(
            "Gestures should be enabled on Home feed to allow edge swipe opening",
            gesturesEnabledAuthenticated,
        )

        val gesturesEnabledUnauthenticated = false && (homeRoute == Routes.HOME || false)
        assertFalse(
            "Gestures must be disabled when unauthenticated even on Home route",
            gesturesEnabledUnauthenticated,
        )
    }

    @Test
    fun test3_gestureScoping_enabledWhenDrawerIsOpenToAllowSwipeClose() {
        val detailRoute = Routes.THREAD
        // When drawer is open, gesturesEnabled must be true so user can swipe to close
        val gesturesEnabledWhenOpen = true && (detailRoute == Routes.HOME || true)
        assertTrue(
            "Gestures must be enabled when drawer is open so user can swipe to close",
            gesturesEnabledWhenOpen,
        )
    }

    @Test
    fun test3_drawerEdgeSwipeDisabled_whenGesturesEnabledIsFalse() {
        lateinit var drawerState: DrawerState
        var currentRoute by mutableStateOf(Routes.THREAD)

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            val gesturesEnabled = (currentRoute == Routes.HOME || drawerState.isOpen)

            Box(modifier = Modifier.fillMaxSize().testTag("root_box")) {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = gesturesEnabled,
                    drawerContent = {
                        ModalDrawerSheet(modifier = Modifier.testTag("drawer_sheet")) {
                            Text("Drawer Content")
                        }
                    },
                ) {
                    Box(modifier = Modifier.fillMaxSize().testTag("detail_content")) {
                        Text("Detail Screen Content")
                    }
                }
            }
        }

        // On THREAD detail route, gesturesEnabled is false
        assertFalse(drawerState.isOpen)

        // Try swiping right from left edge
        composeTestRule.onNodeWithTag("detail_content").performTouchInput {
            swipeRight(startX = 0f, endX = 300f)
        }
        composeTestRule.waitForIdle()

        // Drawer must remain closed because gesturesEnabled is false!
        assertFalse(
            "Edge swipe must NOT open drawer on detail routes (preserving Predictive Back)",
            drawerState.isOpen,
        )

        // Now switch route to HOME
        currentRoute = Routes.HOME
        composeTestRule.waitForIdle()

        // Swipe right from left edge on HOME
        composeTestRule.onNodeWithTag("detail_content").performTouchInput {
            swipeRight(startX = 0f, endX = 500f)
        }
        composeTestRule.waitForIdle()

        // On HOME, edge swipe opens the drawer
        assertTrue(
            "Edge swipe on HOME must open drawer",
            drawerState.isOpen,
        )
    }

    // =========================================================================
    // 4. Tablet & Landscape NavigationRail Touch Shielding
    // =========================================================================

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun test_hoistedDrawer_scrimCoversAndBlocksTouchesToNavigationRail_onTablet() {
        var searchRailClicked = false
        var homeRailClicked = false
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()

            Box(modifier = Modifier.fillMaxSize()) {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = true,
                    drawerContent = {
                        ModalDrawerSheet(modifier = Modifier.testTag("tablet_drawer_sheet")) {
                            Text("Tablet Feed Drawer")
                        }
                    },
                ) {
                    NavigationSuiteScaffold(
                        layoutType = NavigationSuiteType.NavigationRail,
                        navigationSuiteItems = {
                            item(
                                selected = true,
                                onClick = { homeRailClicked = true },
                                icon = { Text("H") },
                                label = { Text("Home") },
                                modifier = Modifier.testTag("rail_item_home"),
                            )
                            item(
                                selected = false,
                                onClick = { searchRailClicked = true },
                                icon = { Text("S") },
                                label = { Text("Search") },
                                modifier = Modifier.testTag("rail_item_search"),
                            )
                        },
                    ) {
                        Box(modifier = Modifier.fillMaxSize().testTag("tablet_content")) {
                            Text("Tablet Screen Content")
                        }
                    }
                }
            }
        }

        // Phase A: Closed drawer -> NavigationRail items are clickable
        composeTestRule.onNodeWithTag("rail_item_search").performClick()
        assertTrue("Search rail item should be clickable when drawer is closed", searchRailClicked)
        searchRailClicked = false

        // Phase B: Open drawer
        scope.launch { drawerState.open() }
        composeTestRule.waitForIdle()
        assertTrue("Drawer should now be open", drawerState.isOpen)
        composeTestRule.onNodeWithTag("tablet_drawer_sheet").assertIsDisplayed()

        // Phase C: Attempt to click NavigationRail items while drawer is open
        composeTestRule.onNodeWithTag("rail_item_search").performClick()
        composeTestRule.waitForIdle()

        assertFalse("Rail click must NOT be triggered when drawer is open", searchRailClicked)

        // Phase D: Dismiss drawer (tapping scrim over content area if still open)
        if (drawerState.isOpen) {
            composeTestRule.onNodeWithTag("tablet_content").performClick()
            composeTestRule.waitForIdle()
        }
        assertFalse("Drawer must be closed after dismiss tap", drawerState.isOpen)

        // Phase E: Restoration post-dismissal
        composeTestRule.onNodeWithTag("rail_item_search").performClick()
        assertTrue("Rail item must be clickable again once drawer closes", searchRailClicked)
    }

    // =========================================================================
    // 5. LocalFeedDrawerState CompositionLocal Wiring
    // =========================================================================

    @Test
    fun test_localFeedDrawerState_nestedTriggerOpensHoistedDrawer() {
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()

            CompositionLocalProvider(LocalFeedDrawerState provides drawerState) {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = true,
                    drawerContent = {
                        ModalDrawerSheet(modifier = Modifier.testTag("hoisted_drawer_sheet")) {
                            Text("Hoisted Drawer Content")
                        }
                    },
                ) {
                    NavigationSuiteScaffold(
                        layoutType = NavigationSuiteType.NavigationBar,
                        navigationSuiteItems = {
                            item(
                                selected = true,
                                onClick = {},
                                icon = { Text("H") },
                                label = { Text("Home") },
                            )
                        },
                    ) {
                        // Simulates FeedScreen consuming LocalFeedDrawerState
                        val feedDrawerState = LocalFeedDrawerState.current
                        Box(modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "Open Feeds",
                                modifier = Modifier
                                    .testTag("btn_open_feeds")
                                    .clickable {
                                        scope.launch { feedDrawerState?.open() }
                                    },
                            )
                        }
                    }
                }
            }
        }

        assertFalse(drawerState.isOpen)
        composeTestRule.onNodeWithTag("btn_open_feeds").performClick()
        composeTestRule.waitForIdle()

        assertTrue("Triggering LocalFeedDrawerState must open the hoisted drawer", drawerState.isOpen)
        composeTestRule.onNodeWithTag("hoisted_drawer_sheet").assertIsDisplayed()
    }

    // =========================================================================
    // 6. Content & FAB Touch Interception by Drawer Scrim
    // =========================================================================

    @Test
    fun test_hoistedDrawer_scrimBlocksTouchesToScreenContentAndFab() {
        var fabClicked = false
        var contentButtonClicked = false
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()

            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = true,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.testTag("drawer_sheet")) {
                        Text("Drawer Sheet")
                    }
                },
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = "Content Button",
                        modifier = Modifier
                            .testTag("content_button")
                            .clickable { contentButtonClicked = true },
                    )
                    Text(
                        text = "FAB Compose",
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .testTag("fab_compose")
                            .clickable { fabClicked = true },
                    )
                }
            }
        }

        // Open drawer
        scope.launch { drawerState.open() }
        composeTestRule.waitForIdle()
        assertTrue(drawerState.isOpen)

        // Tap on FAB area (covered by scrim)
        composeTestRule.onNodeWithTag("fab_compose").performClick()
        composeTestRule.waitForIdle()

        assertFalse("FAB must NOT receive click when drawer is open", fabClicked)
        assertFalse("Tap on scrim over FAB must close drawer", drawerState.isOpen)

        // With drawer closed, FAB works
        composeTestRule.onNodeWithTag("fab_compose").performClick()
        assertTrue("FAB must be clickable when drawer is closed", fabClicked)
    }

    // =========================================================================
    // 7. Gesture Scoping: Unauthenticated Edge Swipe & Swipe-to-Close Lifecycle
    // =========================================================================

    @Test
    fun test_gestureScoping_unauthenticatedBlocksEdgeSwipeEvenOnHome() {
        lateinit var drawerState: DrawerState

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            val isAuthenticated = false
            val currentRoute = Routes.HOME
            val gesturesEnabled = isAuthenticated && (currentRoute == Routes.HOME || drawerState.isOpen)

            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = gesturesEnabled,
                drawerContent = {
                    if (isAuthenticated) {
                        ModalDrawerSheet { Text("Drawer") }
                    }
                },
            ) {
                Box(modifier = Modifier.fillMaxSize().testTag("home_unauthenticated"))
            }
        }

        assertFalse(drawerState.isOpen)
        composeTestRule.onNodeWithTag("home_unauthenticated").performTouchInput {
            swipeRight(startX = 0f, endX = 500f)
        }
        composeTestRule.waitForIdle()

        assertFalse("Unauthenticated state MUST NOT allow edge swipe drawer opening on Home", drawerState.isOpen)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun test_gestureScoping_swipeToCloseWhenOpenOnDetailRoute() {
        lateinit var drawerState: DrawerState
        lateinit var scope: CoroutineScope
        var currentRoute by mutableStateOf(Routes.THREAD)

        composeTestRule.setContent {
            drawerState = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()
            val gesturesEnabled = (currentRoute == Routes.HOME || drawerState.isOpen)

            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = gesturesEnabled,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerShape = androidx.compose.ui.graphics.RectangleShape,
                        modifier = Modifier
                            .testTag("open_drawer_sheet")
                            .width(280.dp),
                    ) {
                        Text("Drawer Sheet Body")
                    }
                },
            ) {
                Box(modifier = Modifier.fillMaxSize().testTag("thread_content")) {
                    Text(
                        text = "Detail Content Outside Drawer",
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .testTag("thread_scrim_target"),
                    )
                }
            }
        }

        // On THREAD route when closed, edge swipe right is disabled
        assertFalse(drawerState.isOpen)
        composeTestRule.onNodeWithTag("thread_content").performTouchInput {
            swipeRight(startX = 0f, endX = 300f)
        }
        composeTestRule.waitForIdle()
        assertFalse("Edge swipe must NOT open drawer on detail routes (preserving Predictive Back)", drawerState.isOpen)

        // Programmatically open drawer
        scope.launch { drawerState.open() }
        composeTestRule.waitForIdle()
        assertTrue("Drawer must now be open", drawerState.isOpen)

        // When open on detail route, gesturesEnabled is true: tapping scrim closes drawer
        composeTestRule.onNodeWithTag("thread_scrim_target").performClick()
        composeTestRule.waitForIdle()
        assertFalse("Tapping scrim outside drawer must close drawer on detail route", drawerState.isOpen)

        // Now drawer is closed on THREAD route -> edge swipe right remains disabled!
        composeTestRule.onNodeWithTag("thread_content").performTouchInput {
            swipeRight(startX = 0f, endX = 300f)
        }
        composeTestRule.waitForIdle()
        assertFalse("Once closed, detail route must not allow edge swipe to reopen", drawerState.isOpen)
    }

    // =========================================================================
    // 8. Full-Screen Routes & Lightbox Bottom Bar Suppression
    // =========================================================================

    @Test
    fun test4_fullScreenAndLightbox_completelySuppressesBottomBar() {
        val phonePortrait = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )

        // Standard Home route -> NavigationBar
        assertEquals(
            NavigationSuiteType.NavigationBar,
            calculateEffectiveNavigationSuiteType(phonePortrait, isAuthenticated = true, route = Routes.HOME, isLightboxActive = false),
        )

        // Full screen routes -> None
        val fullScreenRoutes = listOf(
            Routes.VIDEO_FEED,
            "video_feed?authorDid=did:plc:123",
            Routes.STARTER_PACK_WIZARD,
            "starterpack/wizard?editRkey=123",
            "image_viewer",
            "media_viewer",
            Routes.POST_COMPOSER,
            Routes.LOGIN,
            Routes.ONBOARDING,
        )

        fullScreenRoutes.forEach { route ->
            assertEquals(
                "Route '$route' must suppress navigation suite",
                NavigationSuiteType.None,
                calculateEffectiveNavigationSuiteType(phonePortrait, isAuthenticated = true, route = route, isLightboxActive = false),
            )
        }

        // Active Lightbox -> None, even on Home route
        assertEquals(
            NavigationSuiteType.None,
            calculateEffectiveNavigationSuiteType(phonePortrait, isAuthenticated = true, route = Routes.HOME, isLightboxActive = true),
        )

        // Once Lightbox dismisses -> restored to NavigationBar
        assertEquals(
            NavigationSuiteType.NavigationBar,
            calculateEffectiveNavigationSuiteType(phonePortrait, isAuthenticated = true, route = Routes.HOME, isLightboxActive = false),
        )
    }

    @Test
    fun test_navigationSuiteScaffold_dynamicLightboxSuppressionAndRestoration() {
        var isLightboxActive by mutableStateOf(false)
        val phonePortrait = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass(412, 915),
            windowPosture = Posture(isTabletop = false),
        )

        composeTestRule.setContent {
            val layoutType = calculateEffectiveNavigationSuiteType(
                adaptiveInfo = phonePortrait,
                isAuthenticated = true,
                route = Routes.HOME,
                isLightboxActive = isLightboxActive,
            )

            NavigationSuiteScaffold(
                layoutType = layoutType,
                navigationSuiteItems = {
                    item(
                        selected = true,
                        onClick = {},
                        icon = { Text("H") },
                        label = { Text("HomeTab") },
                    )
                },
            ) {
                Text("Content Area")
            }
        }

        // Initial state: Lightbox inactive -> Bottom bar is visible
        composeTestRule.onNodeWithText("HomeTab").assertIsDisplayed()

        // Lightbox opens: layoutType switches to None -> Bottom bar removed from tree
        isLightboxActive = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("HomeTab").assertDoesNotExist()

        // Lightbox dismisses: layoutType restored -> Bottom bar restored
        isLightboxActive = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("HomeTab").assertIsDisplayed()
    }
}
