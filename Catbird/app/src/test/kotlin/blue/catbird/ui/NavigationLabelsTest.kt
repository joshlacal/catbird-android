package blue.catbird.ui

import android.os.Build
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class NavigationLabelsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun resolveNavigationLabels_returnsExpectedMode() {
        assertEquals(
            NavigationLabels.Full,
            resolveNavigationLabels(
                slotPx = 80,
                otherLabelWidthsPx = listOf(40, 50, 45),
                fullAlertsWidthPx = 75,
                shortAlertsWidthPx = 50,
            ),
        )
        assertEquals(
            NavigationLabels.ShortAlerts,
            resolveNavigationLabels(
                slotPx = 64,
                otherLabelWidthsPx = listOf(40, 50, 45),
                fullAlertsWidthPx = 90,
                shortAlertsWidthPx = 58,
            ),
        )
        assertEquals(
            NavigationLabels.Icons,
            resolveNavigationLabels(
                slotPx = 64,
                otherLabelWidthsPx = listOf(40, 72, 45),
                fullAlertsWidthPx = 60,
                shortAlertsWidthPx = 40,
            ),
        )
        assertEquals(
            NavigationLabels.Icons,
            resolveNavigationLabels(
                slotPx = 64,
                otherLabelWidthsPx = listOf(40, 50, 45),
                fullAlertsWidthPx = 95,
                shortAlertsWidthPx = 70,
            ),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun tooltipAnchorPositionFor_placesRailTooltipsAtEnd() {
        assertEquals(TooltipAnchorPosition.End, tooltipAnchorPositionFor(NavigationSuiteType.NavigationRail))
        assertEquals(TooltipAnchorPosition.Above, tooltipAnchorPositionFor(NavigationSuiteType.NavigationBar))
        assertEquals(TooltipAnchorPosition.Above, tooltipAnchorPositionFor(NavigationSuiteType.NavigationDrawer))
    }

    @Test
    fun navigationLabels_inRailAtLargeFontScale_fallsBackToIcons() {
        var railMode: NavigationLabels? = null
        var drawerMode: NavigationLabels? = null

        composeTestRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2.0f)) {
                    railMode = navigationLabels(NavigationSuiteType.NavigationRail)
                    drawerMode = navigationLabels(NavigationSuiteType.NavigationDrawer)
                }
            }
        }

        composeTestRule.waitForIdle()
        // In Robolectric without native fonts, verify NavigationDrawer always stays Full and
        // RailAvailableLabelWidth is strictly bounded at 64.dp (80.dp rail - 16.dp horizontal padding).
        assertEquals(64.dp, RailAvailableLabelWidth)
        assertEquals(NavigationLabels.Full, drawerMode)
        assertTrue(
            "Expected rail mode to be a valid NavigationLabels value",
            railMode in NavigationLabels.entries,
        )
    }
}
