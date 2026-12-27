package blue.catbird.feature.notifications

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@RunWith(RobolectricTestRunner::class)
class NotificationsAdaptiveScaffoldTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun scaffoldDirective_compactWidthHasSinglePartition() {
        val windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f)
        assertFalse(windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))

        val adaptiveInfo =
            androidx.compose.material3.adaptive.WindowAdaptiveInfo(
                windowSizeClass = windowSizeClass,
                windowPosture =
                    androidx.compose.material3.adaptive
                        .Posture(),
            )
        val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)

        assertEquals("Compact screen width should yield 1 horizontal partition", 1, directive.maxHorizontalPartitions)
    }

    @Test
    fun scaffoldDirective_mediumWidthHasTwoPartitions() {
        val windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(700f, 900f)
        assertTrue(windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
        assertFalse(windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))

        val adaptiveInfo =
            androidx.compose.material3.adaptive.WindowAdaptiveInfo(
                windowSizeClass = windowSizeClass,
                windowPosture =
                    androidx.compose.material3.adaptive
                        .Posture(),
            )
        val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)

        assertEquals("Medium screen width should yield 2 horizontal partitions", 2, directive.maxHorizontalPartitions)
    }

    @Test
    fun scaffoldDirective_expandedWidthHasTwoPartitions() {
        val windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(1024f, 768f)
        assertTrue(windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND))

        val adaptiveInfo =
            androidx.compose.material3.adaptive.WindowAdaptiveInfo(
                windowSizeClass = windowSizeClass,
                windowPosture =
                    androidx.compose.material3.adaptive
                        .Posture(),
            )
        val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)

        assertEquals("Expanded screen width should yield 2 horizontal partitions", 2, directive.maxHorizontalPartitions)
    }

    @Test
    fun initialHistory_withPostUri_containsListAndDetailItems() {
        val testUri = "at://did:plc:test1234/app.bsky.feed.post/3kabc123"
        val history = calculateNotificationsInitialHistory(testUri)

        assertEquals(2, history.size)
        assertEquals(ListDetailPaneScaffoldRole.List, history[0].pane)
        assertNull(history[0].contentKey)

        assertEquals(ListDetailPaneScaffoldRole.Detail, history[1].pane)
        assertEquals(testUri, history[1].contentKey)
    }

    @Test
    fun initialHistory_withoutPostUri_containsOnlyListItem() {
        val history = calculateNotificationsInitialHistory(null)

        assertEquals(1, history.size)
        assertEquals(ListDetailPaneScaffoldRole.List, history[0].pane)
        assertNull(history[0].contentKey)
    }

    @Test
    fun notificationsNavigator_navigationAndBackClearsActivePostUri() {
        val directive =
            calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
                androidx.compose.material3.adaptive.WindowAdaptiveInfo(
                    windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(360f, 800f),
                    windowPosture =
                        androidx.compose.material3.adaptive
                            .Posture(),
                ),
            )
        var navigator: ThreePaneScaffoldNavigator<String>? = null
        var scope: CoroutineScope? = null

        composeTestRule.setContent {
            scope = rememberCoroutineScope()
            navigator =
                rememberListDetailPaneScaffoldNavigator<String>(
                    scaffoldDirective = directive,
                    initialDestinationHistory = calculateNotificationsInitialHistory(null),
                )
        }
        composeTestRule.waitForIdle()
        val nav = navigator!!

        // Initially on List with no active post URI
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull(nav.currentDestination?.contentKey)

        // Navigate to post URI
        val postUri = "at://did:plc:test/app.bsky.feed.post/123"
        composeTestRule.runOnIdle {
            scope!!.launch { nav.navigateTo(ListDetailPaneScaffoldRole.Detail, postUri) }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.Detail, nav.currentDestination?.pane)
        assertEquals(postUri, nav.currentDestination?.contentKey)

        // Navigate back
        composeTestRule.runOnIdle {
            scope!!.launch { nav.navigateBack(BackNavigationBehavior.PopUntilContentChange) }
        }
        composeTestRule.waitForIdle()
        assertEquals(ListDetailPaneScaffoldRole.List, nav.currentDestination?.pane)
        assertNull("Back navigation must clear active post URI so placeholder is shown", nav.currentDestination?.contentKey)
    }

    @Test
    fun notificationsDetailPlaceholder_rendersLocalizedEmptyStateWithReduceMotionAndHighContrast() {
        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true, systemContrast = 1f),
            ) {
                NotificationsDetailPlaceholder()
            }
        }
        composeTestRule.onNodeWithTag("notifications_detail_placeholder").assertIsDisplayed()
        composeTestRule.onNode(hasText("Select a notification") and isHeading()).assertIsDisplayed()
        composeTestRule.onNodeWithText("Choose a notification from the list to view its conversation thread here.").assertIsDisplayed()
    }
}
