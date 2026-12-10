package blue.catbird.feature.notifications

import android.os.Build
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
 * Empirical stress tests for [NotificationsAdaptiveScaffold]:
 * 1. Scaffold directive partitioning across exact breakpoint edges:
 *    - 599dp -> 1 partition (Compact width)
 *    - 600dp -> 2 partitions (Medium width with two panes enabled)
 *    - 839dp -> 2 partitions (Medium width upper bound)
 *    - 840dp -> 2 partitions (Expanded width lower bound)
 * 2. Back-navigation behaviors when selecting notification post URIs and popping:
 *    - Single-pane back-navigation (List -> Detail -> List).
 *    - Multi-hop nested thread navigation and LIFO pop stack.
 *    - Two-pane back-navigation with [BackNavigationBehavior.PopUntilContentChange].
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class NotificationsAdaptiveStressTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. Exact Breakpoint Edge Verification for Directive Partitioning
    // =========================================================================

    @Test
    fun `exact breakpoint boundary 599dp yields 1 partition while 600dp yields 2 partitions`() {
        // 599dp: Compact width upper bound -> 1 partition
        val compactUpper = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(599f, 800f),
            windowPosture = Posture(),
        )
        assertFalse(compactUpper.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
        val compactDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(compactUpper)
        assertEquals("599dp must yield 1 horizontal partition", 1, compactDirective.maxHorizontalPartitions)

        // 600dp: Medium width lower bound -> 2 partitions
        val mediumLower = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(600f, 800f),
            windowPosture = Posture(),
        )
        assertTrue(mediumLower.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
        assertFalse(mediumLower.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))
        val mediumDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(mediumLower)
        assertEquals("600dp must yield 2 horizontal partitions", 2, mediumDirective.maxHorizontalPartitions)
    }

    @Test
    fun `exact breakpoint boundary 839dp yields 2 partitions and 840dp yields 2 partitions`() {
        // 839dp: Medium width upper bound -> 2 partitions
        val mediumUpper = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(839f, 800f),
            windowPosture = Posture(),
        )
        assertTrue(mediumUpper.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
        assertFalse(mediumUpper.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))
        val mediumDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(mediumUpper)
        assertEquals("839dp must yield 2 horizontal partitions", 2, mediumDirective.maxHorizontalPartitions)

        // 840dp: Expanded width lower bound -> 2 partitions
        val expandedLower = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(840f, 800f),
            windowPosture = Posture(),
        )
        assertTrue(expandedLower.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))
        val expandedDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(expandedLower)
        assertEquals("840dp must yield 2 horizontal partitions", 2, expandedDirective.maxHorizontalPartitions)
    }

    @Test
    fun `fractional and sub-dp boundary thresholds preserve directive partition transitions`() {
        val testCases = listOf(
            Pair(598.99f, 1),
            Pair(599.00f, 1),
            Pair(599.50f, 1),
            Pair(599.99f, 1),
            Pair(600.00f, 2),
            Pair(600.01f, 2),
            Pair(838.99f, 2),
            Pair(839.00f, 2),
            Pair(839.50f, 2),
            Pair(839.99f, 2),
            Pair(840.00f, 2),
            Pair(840.01f, 2),
        )

        for ((width, expectedPartitions) in testCases) {
            val adaptiveInfo = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 800f),
                windowPosture = Posture(),
            )
            val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
            assertEquals("Width $width dp failed partition expectation", expectedPartitions, directive.maxHorizontalPartitions)
        }
    }

    @Test
    fun `wide range sweep across compact, medium, and expanded widths confirms invariant partitions`() {
        // Compact widths: 280dp to 599dp -> all 1 partition
        listOf(280f, 320f, 360f, 400f, 480f, 520f, 580f, 599f).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 800f),
                windowPosture = Posture(),
            )
            val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(info)
            assertEquals("Compact width $width dp must have 1 partition", 1, directive.maxHorizontalPartitions)
        }

        // Medium widths: 600dp to 839dp -> all 2 partitions
        listOf(600f, 640f, 700f, 720f, 768f, 800f, 820f, 839f).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 800f),
                windowPosture = Posture(),
            )
            val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(info)
            assertEquals("Medium width $width dp must have 2 partitions", 2, directive.maxHorizontalPartitions)
        }

        // Expanded widths: 840dp to 2560dp -> all 2 partitions
        listOf(840f, 900f, 1024f, 1200f, 1440f, 1600f, 1920f, 2560f).forEach { width ->
            val info = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 800f),
                windowPosture = Posture(),
            )
            val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(info)
            assertEquals("Expanded width $width dp must have 2 partitions", 2, directive.maxHorizontalPartitions)
        }
    }

    @Test
    fun `partitioning invariant across different height size classes`() {
        val sampleHeights = listOf(360f, 479f, 480f, 600f, 900f, 1200f)

        for (height in sampleHeights) {
            // At 599dp width, any height must yield 1 partition
            val compact = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(599f, height),
                windowPosture = Posture(),
            )
            assertEquals(1, calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(compact).maxHorizontalPartitions)

            // At 600dp width, any height must yield 2 partitions
            val medium = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(600f, height),
                windowPosture = Posture(),
            )
            assertEquals(2, calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(medium).maxHorizontalPartitions)

            // At 839dp width, any height must yield 2 partitions
            val mediumUpper = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(839f, height),
                windowPosture = Posture(),
            )
            assertEquals(2, calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(mediumUpper).maxHorizontalPartitions)

            // At 840dp width, any height must yield 2 partitions
            val expanded = WindowAdaptiveInfo(
                windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(840f, height),
                windowPosture = Posture(),
            )
            assertEquals(2, calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(expanded).maxHorizontalPartitions)
        }
    }

    // =========================================================================
    // 2. Back-Navigation When Selecting Notification Post URI and Popping
    // =========================================================================

    @Test
    fun `single-pane back-navigation transitions from List to Detail with post URI and pops back to List`() {
        // Compact width: 1 partition
        val compactDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f), Posture()),
        )
        assertEquals(1, compactDirective.maxHorizontalPartitions)

        var navigator: ThreePaneScaffoldNavigator<String>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<String>(
                scaffoldDirective = compactDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        // Initially at List pane
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse("At root list, cannot navigate back", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))

        // Select a notification targeting a post URI
        val testPostUri = "at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.post/3kabc123"
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateTo(ListDetailPaneScaffoldRole.Detail, testPostUri)
            }
        }
        composeTestRule.waitForIdle()

        // Detail pane is active with testPostUri
        assertEquals(ListDetailPaneScaffoldRole.Detail, nav.currentDestination?.pane)
        assertEquals(testPostUri, nav.currentDestination?.contentKey)
        assertEquals(PaneAdaptedValue.Hidden, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertTrue("In detail pane, can navigate back", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))

        // Pop back to list pane
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()

        // Returned to List pane
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Hidden, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])
        assertFalse("Back at root list, cannot navigate back further", nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    @Test
    fun `multi-hop nested thread navigation pops through post history in LIFO order`() {
        val compactDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 800f), Posture()),
        )

        var navigator: ThreePaneScaffoldNavigator<String>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<String>(
                scaffoldDirective = compactDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        val uris = listOf(
            "at://did:plc:alice/app.bsky.feed.post/post_1",
            "at://did:plc:bob/app.bsky.feed.post/post_2",
            "at://did:plc:charlie/app.bsky.feed.post/post_3",
        )

        // Navigate through nested thread posts: 1 -> 2 -> 3
        for (uri in uris) {
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, uri)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals(uri, nav.currentDestination?.contentKey)
        }

        // Pop 1: from post_3 back to post_2
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(uris[1], nav.currentDestination?.contentKey)

        // Pop 2: from post_2 back to post_1
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(uris[0], nav.currentDestination?.contentKey)

        // Pop 3: from post_1 back to List
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    @Test
    fun `two-pane back-navigation with PopUntilContentChange unwinds detail selections while preserving dual-pane visibility`() {
        // Medium width (700dp): 2 partitions
        val mediumDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(700f, 800f), Posture()),
        )
        assertEquals(2, mediumDirective.maxHorizontalPartitions)

        var navigator: ThreePaneScaffoldNavigator<String>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<String>(
                scaffoldDirective = mediumDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        // Both panes visible in medium two-pane layout
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])

        val uriA = "at://did:plc:user1/app.bsky.feed.post/alpha"
        val uriB = "at://did:plc:user2/app.bsky.feed.post/beta"

        // Navigate to uriA
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateTo(ListDetailPaneScaffoldRole.Detail, uriA)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(uriA, nav.currentDestination?.contentKey)

        // Navigate to uriB
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateTo(ListDetailPaneScaffoldRole.Detail, uriB)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(uriB, nav.currentDestination?.contentKey)

        // Pop with PopUntilContentChange: pops uriB and returns to uriA
        assertTrue(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(uriA, nav.currentDestination?.contentKey)
        // Both panes remain expanded
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.List])
        assertEquals(PaneAdaptedValue.Expanded, nav.scaffoldValue[ListDetailPaneScaffoldRole.Detail])

        // Pop again: pops uriA and returns to initial List destination
        assertTrue(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }

    @Test
    fun `rapid push and pop 50 notifications cycles leaves clean null contentKey in dual-pane`() {
        val mediumDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(700f, 800f), Posture()),
        )

        var navigator: ThreePaneScaffoldNavigator<String>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<String>(
                scaffoldDirective = mediumDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        for (i in 1..50) {
            val testUri = "at://did:plc:stress_user/app.bsky.feed.post/post_$i"

            // Navigate to notification detail
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, testUri)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals(testUri, nav.currentDestination?.contentKey)

            // Pop back to list
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                }
            }
            composeTestRule.waitForIdle()

            assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
            assertNull("Iteration $i: contentKey must be null so placeholder renders", nav.currentDestination?.contentKey)
            assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
        }
    }

    @Test
    fun `deep multi-hop thread navigation with 10 nested replies unwinds completely to null contentKey`() {
        val compactDirective = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f), Posture()),
        )

        var navigator: ThreePaneScaffoldNavigator<String>? = null
        var coroutineScope: CoroutineScope? = null

        composeTestRule.setContent {
            coroutineScope = rememberCoroutineScope()
            navigator = rememberListDetailPaneScaffoldNavigator<String>(
                scaffoldDirective = compactDirective,
                initialDestinationHistory = listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                ),
            )
        }

        composeTestRule.waitForIdle()
        val nav = navigator!!

        val depth = 10
        val nestedUris = (1..depth).map { "at://did:plc:user/app.bsky.feed.post/nested_$it" }

        // Navigate 10 levels deep
        for (uri in nestedUris) {
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateTo(ListDetailPaneScaffoldRole.Detail, uri)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals(uri, nav.currentDestination?.contentKey)
        }

        // Unwind all 10 levels in LIFO order
        for (i in (depth - 1) downTo 1) {
            composeTestRule.runOnIdle {
                coroutineScope!!.launch {
                    nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
                }
            }
            composeTestRule.waitForIdle()
            assertEquals("Unwinding to level $i", nestedUris[i - 1], nav.currentDestination?.contentKey)
        }

        // Final pop to List
        composeTestRule.runOnIdle {
            coroutineScope!!.launch {
                nav.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)
        assertFalse(nav.canNavigateBack(BackNavigationBehavior.PopUntilContentChange))
    }
}

