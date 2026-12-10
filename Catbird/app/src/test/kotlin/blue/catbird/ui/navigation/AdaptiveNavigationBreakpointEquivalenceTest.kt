package blue.catbird.ui.navigation

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import blue.catbird.ui.calculateAdaptiveNavigationSuiteType
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins calculateAdaptiveNavigationSuiteType to the decision table it had while it read the
 * deprecated width/height enums: COMPACT height = minHeightDp < 480, MEDIUM width =
 * 600 <= minWidthDp < 840, EXPANDED width = minWidthDp >= 840 (including V2 large/xlarge).
 */
class AdaptiveNavigationBreakpointEquivalenceTest {
    private val widths = listOf(0, 1, 359, 360, 599, 600, 601, 700, 839, 840, 841, 1024, 1199, 1200, 1599, 1600, 2000)
    private val heights = listOf(0, 1, 360, 479, 480, 481, 700, 899, 900, 901, 1400)

    private fun expected(
        widthDp: Int,
        heightDp: Int,
        tabletop: Boolean,
    ): NavigationSuiteType {
        val compactHeight = heightDp < 480
        val expandedWidth = widthDp >= 840
        val mediumWidth = widthDp in 600 until 840
        return when {
            expandedWidth && !tabletop && !compactHeight -> NavigationSuiteType.NavigationDrawer
            mediumWidth || tabletop || compactHeight -> NavigationSuiteType.NavigationRail
            else -> NavigationSuiteType.NavigationBar
        }
    }

    private fun sizeClasses(
        w: Int,
        h: Int,
    ): List<Pair<String, WindowSizeClass>> =
        listOf(
            "raw" to WindowSizeClass(w, h),
            "v1" to WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(w, h),
            "v2" to WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(w, h),
        )

    @Test
    fun `navigation suite matches legacy size-class table across breakpoint edges`() {
        val cases =
            widths.flatMap { w ->
                heights.flatMap { h ->
                    listOf(false, true).flatMap { tabletop ->
                        sizeClasses(w, h).map { (label, sizeClass) -> Triple("$label ${w}x$h", sizeClass, tabletop) }
                    }
                }
            }
        val mismatches =
            cases.mapNotNull { (label, sizeClass, tabletop) ->
                val info = WindowAdaptiveInfo(sizeClass, Posture(isTabletop = tabletop))
                val actual = calculateAdaptiveNavigationSuiteType(info)
                val want = expected(sizeClass.minWidthDp, sizeClass.minHeightDp, tabletop)
                if (actual == want) null else "$label tabletop=$tabletop: $actual != $want"
            }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
    }
}
