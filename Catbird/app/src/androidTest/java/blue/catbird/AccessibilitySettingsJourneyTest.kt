package blue.catbird

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.settings.AccessibilitySettingsScreen
import blue.catbird.feature.settings.ContentMediaSettingsScreen
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdDarkScheme
import blue.catbird.theme.CatbirdLightScheme
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalUiPreferences
import blue.catbird.theme.withAccent
import blue.catbird.theme.withSystemContrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessibilitySettingsJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val settings by lazy { SettingsRepository(InstrumentationRegistry.getInstrumentation().targetContext) }

    @Volatile private var motionApplied = false

    @Volatile private var contrastApplied = false

    private fun assertGutter(
        above: String,
        below: String,
    ) {
        // A narrow viewport can recycle the first switch before the last one appears.
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText(above))
        list.performScrollToNode(hasText(below))
        val first = compose.onNodeWithText(above).assertIsDisplayed().fetchSemanticsNode()
        val second = compose.onNodeWithText(below).assertIsDisplayed().fetchSemanticsNode()
        compose.runOnIdle {
            val gapPx = second.touchBoundsInRoot.top - first.touchBoundsInRoot.bottom
            val minimumPx = with(first.layoutInfo.density) { 8.dp.roundToPx() }
            assertTrue("$above and $below leave only $gapPx px", gapPx >= minimumPx)
        }
    }

    private fun openAccessibility(dark: Boolean) {
        val activity = compose.activity
        val normal = if (dark) CatbirdDarkScheme else CatbirdLightScheme
        val high = normal.withAccent(AccentColor.Catbird, dark).withSystemContrast(1f)
        compose.runOnUiThread {
            activity.setContent {
                CatbirdTheme(darkTheme = dark, dynamicColor = false) {
                    val accessibility = LocalAccessibilityPreferences.current
                    val choices = LocalUiPreferences.current
                    val palette = MaterialTheme.colorScheme
                    SideEffect {
                        motionApplied = choices.reduceMotion && accessibility.reduceMotion
                        contrastApplied = choices.increaseContrast && palette.onSurfaceVariant == high.onSurfaceVariant
                    }
                    AccessibilitySettingsScreen(onBack = {})
                }
            }
        }
    }

    @Test
    fun wholeRowsToggleAndSurviveActivityRelaunch() {
        val initial = settings.uiPreferences
        try {
            settings.reduceMotion = false
            settings.increaseContrast = false
            openAccessibility(dark = false)
            val motion = compose.onNodeWithText("Reduce motion")
            val contrast = compose.onNodeWithText("Increase contrast")
            motion.assertIsOff().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            contrast.assertIsOff().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            assertGutter("Require alt text before posting", "Display larger alt text badges")
            captureExpressiveScreen("accessibility-alt-text", compose.onRoot())
            assertGutter("Reduce motion", "Increase contrast")
            captureExpressiveScreen("accessibility-light", compose.onRoot())
            motion.performClick()
            motion.assertIsOn()
            contrast.performClick()
            contrast.assertIsOn()
            compose.waitUntil(5_000) { motionApplied && contrastApplied }
            captureExpressiveScreen("accessibility-light-contrast", compose.onRoot())

            compose.activityRule.scenario.recreate()
            motionApplied = false
            contrastApplied = false
            openAccessibility(dark = true)
            compose.waitUntil(5_000) { motionApplied && contrastApplied }
            motion.assertIsOn()
            contrast.assertIsOn()
            captureExpressiveScreen("accessibility-dark-relaunch", compose.onRoot())
            motion.performClick()
            contrast.performClick()
            compose.waitUntil(5_000) { !motionApplied && !contrastApplied }
            assertEquals(initial.copy(reduceMotion = false, increaseContrast = false), settings.uiPreferences)
        } finally {
            settings.reduceMotion = initial.reduceMotion
            settings.increaseContrast = initial.increaseContrast
        }
    }

    @Test
    fun contentSettingsAllowHidingTrendingVideos() {
        val initial = settings.trendingVideosDisabled
        try {
            settings.trendingVideosDisabled = false
            val activity = compose.activity
            compose.runOnUiThread {
                activity.setContent {
                    CatbirdTheme(darkTheme = false, dynamicColor = false) {
                        ContentMediaSettingsScreen(onBack = {}, onSmartFiltersClick = {})
                    }
                }
            }
            compose.onNodeWithContentDescription("Back").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val list = compose.onNode(hasScrollToIndexAction())
            val switches =
                listOf(
                    "Use in-app browser to open links",
                    "Autoplay videos and GIFs",
                    "Enable trending topics",
                    "Show trending videos",
                )
            for (title in switches) {
                list.performScrollToNode(hasText(title))
                compose.onNodeWithText(title).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            switches.zipWithNext().forEach { (first, second) -> assertGutter(first, second) }
            val row = compose.onNodeWithText("Show trending videos")
            row.assertIsOn().assertHeightIsAtLeast(48.dp).performClick()
            row.assertIsOff()
            assertTrue(settings.trendingVideosDisabled)
            captureExpressiveScreen("content-hide-videos", compose.onRoot())
            list.performScrollToNode(hasText("Enable Adult Content"))
            compose.onNodeWithText("Enable Adult Content").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            list.performScrollToNode(hasText("Graphic Media"))
            captureExpressiveScreen("content-filter-controls", compose.onRoot())
        } finally {
            settings.trendingVideosDisabled = initial
        }
    }
}
