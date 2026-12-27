package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.CatbirdDestinationScaffold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdaptiveNavigationLabelsTest {
    @get:Rule val ui = createComposeRule()

    private val actions = mutableListOf<TopLevelDestination>()

    private fun showNavigation(
        compactLargeText: Boolean = false,
        rtl: Boolean = false,
    ) {
        ui.setContent {
            var selected by remember { mutableStateOf(TopLevelDestination.Home) }
            val density = LocalDensity.current
            val compact = Density(maxOf(LocalWindowInfo.current.containerSize.width / 320f, density.density), 2f)
            CompositionLocalProvider(
                LocalDensity provides if (compactLargeText) compact else density,
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LocalLayoutDirection.current,
            ) {
                CatbirdTheme(dynamicColor = false) {
                    CatbirdDestinationScaffold(
                        layoutType = NavigationSuiteType.NavigationBar,
                        currentTab = selected.route,
                        unreadChatCount = 7,
                        notificationBadgeLabel = "2",
                        onSelect = {
                            actions += it
                            selected = it
                        },
                    ) { Box(Modifier.fillMaxSize().testTag("feed-viewport")) }
                }
            }
        }
    }

    @Test
    fun scrollingEdgeCannotSelectAnotherTab() = checkBoundary(false)

    @Test
    fun mirroredScrollingEdgeCannotSelectAnotherTab() = checkBoundary(true)

    private fun checkBoundary(rtl: Boolean) {
        showNavigation(rtl = rtl)
        val viewport = ui.onNodeWithTag("feed-viewport").fetchSemanticsNode()
        val edge = viewport.boundsInRoot.bottom
        val gutter = with(viewport.layoutInfo.density) { 8.dp.roundToPx() }
        val barHeight = with(viewport.layoutInfo.density) { 80.dp.roundToPx() }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        captureExpressiveScreen(if (rtl) "boundary-rtl" else "boundary-ltr", ui.onRoot())
        for (item in TopLevelDestination.entries) {
            val name = context.getString(item.labelRes)
            val iconOnly = ui.onAllNodesWithText(name).fetchSemanticsNodes().isEmpty()
            val tab =
                if (iconOnly) {
                    ui.onNode(hasClickAction() and hasContentDescription(name))
                } else {
                    ui.onNodeWithText(name)
                }
            tab.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val frame = tab.fetchSemanticsNode().boundsInRoot
            assertTrue("$item gap: ${frame.top - edge}px", frame.top - edge >= gutter)
            // Padding outside Material's default minimum would shrink the content viewport.
            if (iconOnly) assertEquals((barHeight - 2 * gutter).toFloat(), frame.height, 1f)
            ui.onRoot().performTouchInput { click(Offset(frame.center.x, edge + gutter / 2f)) }
            ui.runOnIdle { assertEquals(emptyList<TopLevelDestination>(), actions) }
            ui.onRoot().performTouchInput { click(frame.center) }
            tab.assertIsSelected()
            ui.runOnIdle {
                assertEquals(listOf(item), actions)
                actions.clear()
            }
        }
    }

    @Test
    fun navigationPreservesEveryDestinationBadgeAndReselection() {
        showNavigation()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinations = TopLevelDestination.entries
        captureExpressiveScreen("navigation-first", ui.onRoot())
        val iconMode = ui.onAllNodesWithText(context.getString(R.string.nav_home)).fetchSemanticsNodes().isEmpty()
        for (count in listOf("7", "2")) {
            if (iconMode) {
                ui.onNode(hasClickAction() and hasStateDescription(count)).assertExists()
            } else {
                ui.onNodeWithText(count, useUnmergedTree = true).assertExists()
            }
        }
        val expectedIcons = InstrumentationRegistry.getArguments().getString("expectNavigationIcons")?.toBooleanStrict()
        for (item in destinations) {
            val name = context.getString(item.labelRes)
            val icon = ui.onAllNodesWithText(name).fetchSemanticsNodes().isEmpty()
            if (expectedIcons != null) assertEquals(expectedIcons, icon)
            val target =
                if (icon) {
                    ui.onNode(hasClickAction() and hasContentDescription(name))
                } else {
                    ui.onNodeWithText(name)
                }
            target.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            target.performClick().assertIsSelected()
        }
        captureExpressiveScreen("navigation-last", ui.onRoot())
        ui.runOnIdle { assertEquals(destinations.toList(), actions) }
    }

    @Test
    fun longPressOnAnIconShowsItsFullLocalizedLabelWithoutNavigating() {
        showNavigation(compactLargeText = true)
        val name = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.nav_notifications)
        ui.onNodeWithText(name).assertDoesNotExist()
        ui.onNode(hasClickAction() and hasContentDescription(name)).performTouchInput { longClick() }
        ui.onNodeWithText(name).assertIsDisplayed()
        ui.runOnIdle { assertEquals(emptyList<TopLevelDestination>(), actions) }
    }
}
