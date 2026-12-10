package blue.catbird.ui.adaptive

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.HingePolicy
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.ui.geometry.Rect
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests verifying that multi-pane scaffolds automatically avoid physical hinges in Book posture
 * and allocate two partitions across medium-width foldables.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
class FoldableScaffoldHingeTest {

    @Test
    fun directive_excludesVerticalHingeInBookPosture() {
        val verticalHingeBounds = Rect(350f, 0f, 374f, 900f)
        val posture = Posture(
            isTabletop = false,
            hingeList = listOf(
                HingeInfo(
                    bounds = verticalHingeBounds,
                    isFlat = false,
                    isVertical = true,
                    isSeparating = true,
                    isOccluding = false,
                ),
            ),
        )

        val adaptiveInfo = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(724f, 900f),
            windowPosture = posture,
        )

        val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            windowAdaptiveInfo = adaptiveInfo,
            verticalHingePolicy = HingePolicy.AvoidSeparating,
        )

        assertEquals("Medium width foldable must produce 2 horizontal partitions", 2, directive.maxHorizontalPartitions)
        assertEquals("Directive must contain exactly 1 excluded bound for the hinge", 1, directive.excludedBounds.size)
        assertEquals("Excluded bound must match physical hinge coordinates", verticalHingeBounds, directive.excludedBounds[0])
    }

    @Test
    fun directive_excludesOccludingHingeOnDualScreenFlatDevice() {
        val seamBounds = Rect(530f, 0f, 570f, 1200f)
        val posture = Posture(
            isTabletop = false,
            hingeList = listOf(
                HingeInfo(
                    bounds = seamBounds,
                    isFlat = true,
                    isVertical = true,
                    isSeparating = true,
                    isOccluding = true,
                ),
            ),
        )

        val adaptiveInfo = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(1100f, 1200f),
            windowPosture = posture,
        )

        val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            windowAdaptiveInfo = adaptiveInfo,
            verticalHingePolicy = HingePolicy.AvoidSeparating,
        )

        assertEquals(2, directive.maxHorizontalPartitions)
        assertTrue(directive.excludedBounds.contains(seamBounds))
    }

    @Test
    fun directive_ignoresNonSeparatingContinuousCrease() {
        val creaseBounds = Rect(500f, 0f, 502f, 1000f)
        val posture = Posture(
            isTabletop = false,
            hingeList = listOf(
                HingeInfo(
                    bounds = creaseBounds,
                    isFlat = true,
                    isVertical = true,
                    isSeparating = false,
                    isOccluding = false,
                ),
            ),
        )

        val adaptiveInfo = WindowAdaptiveInfo(
            windowSizeClass = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(1000f, 1000f),
            windowPosture = posture,
        )

        val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(
            windowAdaptiveInfo = adaptiveInfo,
            verticalHingePolicy = HingePolicy.AvoidSeparating,
        )

        assertEquals(2, directive.maxHorizontalPartitions)
        assertTrue("Non-separating flat crease must not be added to excludedBounds", directive.excludedBounds.isEmpty())
    }
}
