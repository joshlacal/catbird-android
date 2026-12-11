package blue.catbird.ui.video

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedVideoVisibilityTest {
    @Test
    fun offscreenBoundsAboveAndBelowViewportReportZeroVisibility() {
        assertEquals(
            0f,
            clippedViewportVisibleFraction(
                bounds = Rect(left = 0f, top = -600f, right = 1000f, bottom = -100f),
                fullWidthPx = 1000f,
                fullHeightPx = 500f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f,
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            clippedViewportVisibleFraction(
                bounds = Rect(left = 0f, top = 2100f, right = 1000f, bottom = 2600f),
                fullWidthPx = 1000f,
                fullHeightPx = 500f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f,
            ),
            0.0001f,
        )
    }

    @Test
    fun partiallyVisibleBoundsReportIntersectedFraction() {
        assertEquals(
            0.5f,
            clippedViewportVisibleFraction(
                bounds = Rect(left = 0f, top = -250f, right = 1000f, bottom = 250f),
                fullWidthPx = 1000f,
                fullHeightPx = 500f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f,
            ),
            0.0001f,
        )
        assertEquals(
            0.25f,
            clippedViewportVisibleFraction(
                bounds = Rect(left = 500f, top = 1750f, right = 1500f, bottom = 2250f),
                fullWidthPx = 1000f,
                fullHeightPx = 500f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f,
            ),
            0.0001f,
        )
    }

    @Test
    fun fullyVisibleAndDegenerateBoundsAreHandledCleanly() {
        assertEquals(
            1f,
            clippedViewportVisibleFraction(
                bounds = Rect(left = 0f, top = 400f, right = 1000f, bottom = 900f),
                fullWidthPx = 1000f,
                fullHeightPx = 500f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f,
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            clippedViewportVisibleFraction(
                bounds = Rect(left = 0f, top = 0f, right = 1000f, bottom = 500f),
                fullWidthPx = 0f,
                fullHeightPx = 500f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f,
            ),
            0.0001f,
        )
    }
}
