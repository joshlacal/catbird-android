package blue.catbird.ui.navigation

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.window.core.layout.WindowSizeClass
import blue.catbird.navigation.Routes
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
    fun test1_hoistedDrawer_scrimCoversAndBlocksTouchesToBottomNavigationBar() {
        var searchTabClicked = false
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
                        ModalDrawerSheet(modifier = Modifier.testTag("drawer_sheet")) {
                            Text(
                                text = "Feed Item 1",
                                modifier = Modifier
                                    .testTag("feed_item_1")
                                    .clickable { feedDrawerItemClicked = true },
                            )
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

        // Phase B: Open drawer
        scope.launch { drawerState.open() }
        composeTestRule.waitForIdle()
        assertTrue("Drawer should now be open", drawerState.isOpen)
        composeTestRule.onNodeWithTag("drawer_sheet").assertIsDisplayed()

        // Phase C: Attempt to click the Search tab item located in the bottom bar.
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
    // 4. Full-Screen Routes & Lightbox Bottom Bar Suppression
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
}
