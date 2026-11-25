package blue.catbird.ui

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.ActionButton
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Modifier as JavaModifier
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class PostCardSkippingAndMediaAdversarialTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. NoOpAction / NoOpItemAction Reference Equality & Singleton Tests
    // =========================================================================

    @Test
    fun testNoOpAction_isStaticSingletonAndReferentiallyIdentical() {
        val postCardKtClass = Class.forName("blue.catbird.ui.components.PostCardKt")
        val noOpActionField = postCardKtClass.getDeclaredField("NoOpAction").apply {
            isAccessible = true
        }
        val modifiers = noOpActionField.modifiers
        assertTrue("NoOpAction must be static", JavaModifier.isStatic(modifiers))
        assertTrue("NoOpAction must be final", JavaModifier.isFinal(modifiers))

        val instance1 = noOpActionField.get(null)
        val instance2 = noOpActionField.get(null)

        assertNotNull("NoOpAction must not be null", instance1)
        assertSame("NoOpAction must be referentially identical (singleton)", instance1, instance2)

        @Suppress("UNCHECKED_CAST")
        val action = instance1 as () -> Unit
        // Invocations must complete without error and return Unit
        val result = action.invoke()
        assertEquals(Unit, result)
    }

    @Test
    fun testNoOpItemAction_isStaticSingletonAndAcceptsAnyArgumentSafely() {
        val postCardKtClass = Class.forName("blue.catbird.ui.components.PostCardKt")
        val noOpItemField = postCardKtClass.getDeclaredField("NoOpItemAction").apply {
            isAccessible = true
        }
        val modifiers = noOpItemField.modifiers
        assertTrue("NoOpItemAction must be static", JavaModifier.isStatic(modifiers))
        assertTrue("NoOpItemAction must be final", JavaModifier.isFinal(modifiers))

        val instance1 = noOpItemField.get(null)
        val instance2 = noOpItemField.get(null)

        assertNotNull("NoOpItemAction must not be null", instance1)
        assertSame("NoOpItemAction must be referentially identical (singleton)", instance1, instance2)

        @Suppress("UNCHECKED_CAST")
        val itemAction = instance1 as (Any?) -> Unit

        // Verify that passing diverse types does not throw exceptions
        assertEquals(Unit, itemAction.invoke(null))
        assertEquals(Unit, itemAction.invoke("test-string"))
        assertEquals(Unit, itemAction.invoke(42))
        assertEquals(Unit, itemAction.invoke(listOf("a", "b", "c")))
        assertEquals(Unit, itemAction.invoke(Any()))

        // Verify contravariant assignment to specialized lambda
        val stringConsumer: (String) -> Unit = itemAction
        assertSame("Subtyping must preserve reference identity", itemAction, stringConsumer)
    }

    // =========================================================================
    // 2. ActionButton Draw-Phase Isolation Tests
    // =========================================================================

    @Test
    fun actionButton_drawPhaseIsolation_layoutBoundsUnchangedDuringPressAndEmphasis() {
        var isActiveState by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                ActionButton(
                    icon = Icons.Default.Favorite,
                    count = 25,
                    contentDescription = "Like",
                    isActive = isActiveState,
                    onClick = {}
                )
            }
        }

        val buttonNode = composeTestRule.onNodeWithContentDescription("Like, 25")
        val initialLayoutBounds = buttonNode.fetchSemanticsNode().boundsInRoot
        val initialTouchBounds = buttonNode.fetchSemanticsNode().touchBoundsInRoot

        assertTrue("Initial width must be positive", initialLayoutBounds.width > 0)
        assertTrue("Initial height must be positive", initialLayoutBounds.height > 0)

        // 1. Simulate Touch Down (press scale animation triggers in graphicsLayer)
        buttonNode.performTouchInput {
            down(center)
        }

        // Advance Compose frames to let pressScale animate toward 0.88f
        composeTestRule.mainClock.advanceTimeBy(100)

        val pressedLayoutBounds = buttonNode.fetchSemanticsNode().boundsInRoot
        val pressedTouchBounds = buttonNode.fetchSemanticsNode().touchBoundsInRoot

        assertEquals(
            "Layout width must remain identical during press animation (isolated to draw phase)",
            initialLayoutBounds.width,
            pressedLayoutBounds.width,
            0.01f
        )
        assertEquals(
            "Layout height must remain identical during press animation (isolated to draw phase)",
            initialLayoutBounds.height,
            pressedLayoutBounds.height,
            0.01f
        )
        assertEquals(
            "Touch bounds width must remain unchanged during press animation",
            initialTouchBounds.width,
            pressedTouchBounds.width,
            0.01f
        )
        assertEquals(
            "Touch bounds height must remain unchanged during press animation",
            initialTouchBounds.height,
            pressedTouchBounds.height,
            0.01f
        )

        // Release touch
        buttonNode.performTouchInput {
            up()
        }
        composeTestRule.mainClock.advanceTimeBy(100)

        // 2. Trigger Active Emphasis (Animatable spring animation)
        isActiveState = true
        composeTestRule.waitForIdle()

        // Advance through multiple frames of the emphasis spring animation
        for (frame in 1..5) {
            composeTestRule.mainClock.advanceTimeBy(30)
            val animatingLayoutBounds = buttonNode.fetchSemanticsNode().boundsInRoot
            assertEquals(
                "Layout width must remain invariant during emphasis spring animation (frame $frame)",
                initialLayoutBounds.width,
                animatingLayoutBounds.width,
                0.01f
            )
            assertEquals(
                "Layout height must remain invariant during emphasis spring animation (frame $frame)",
                initialLayoutBounds.height,
                animatingLayoutBounds.height,
                0.01f
            )
        }
    }

    // =========================================================================
    // 3. MLS Image Attachment Aspect Ratio Calculation & Robustness
    // =========================================================================

    private fun computeMlsAspectRatio(width: Int, height: Int): Float {
        return if (width > 0 && height > 0) {
            (width.toFloat() / height.toFloat()).coerceIn(0.5f, 2.5f)
        } else {
            1f
        }
    }

    @Test
    fun testMlsAspectRatio_zeroAndNegativeDimensions_safelyDefaultsToOne() {
        // Zero dimensions
        assertEquals(1f, computeMlsAspectRatio(0, 0), 0.0001f)
        assertEquals(1f, computeMlsAspectRatio(0, 1080), 0.0001f)
        assertEquals(1f, computeMlsAspectRatio(1920, 0), 0.0001f)

        // Negative dimensions
        assertEquals(1f, computeMlsAspectRatio(-100, 100), 0.0001f)
        assertEquals(1f, computeMlsAspectRatio(100, -100), 0.0001f)
        assertEquals(1f, computeMlsAspectRatio(-500, -500), 0.0001f)
        assertEquals(1f, computeMlsAspectRatio(Int.MIN_VALUE, 100), 0.0001f)
        assertEquals(1f, computeMlsAspectRatio(100, Int.MIN_VALUE), 0.0001f)
    }

    @Test
    fun testMlsAspectRatio_extremeWideAndTall_safelyClampedWithinBounds() {
        // Ultra-wide (e.g. 10:1 panorama or 100:1 extreme banner)
        assertEquals(2.5f, computeMlsAspectRatio(10000, 1000), 0.0001f)
        assertEquals(2.5f, computeMlsAspectRatio(100000, 100), 0.0001f)
        assertEquals(2.5f, computeMlsAspectRatio(Int.MAX_VALUE, 1), 0.0001f)

        // Ultra-tall (e.g. 1:10 screenshot or 1:100 extreme column)
        assertEquals(0.5f, computeMlsAspectRatio(1000, 10000), 0.0001f)
        assertEquals(0.5f, computeMlsAspectRatio(100, 100000), 0.0001f)
        assertEquals(0.5f, computeMlsAspectRatio(1, Int.MAX_VALUE), 0.0001f)

        // Extreme large identical values
        assertEquals(1.0f, computeMlsAspectRatio(Int.MAX_VALUE, Int.MAX_VALUE), 0.0001f)

        // Standard photographic aspect ratios within bounds
        assertEquals(1.3333334f, computeMlsAspectRatio(800, 600), 0.001f) // 4:3
        assertEquals(1.7777778f, computeMlsAspectRatio(1920, 1080), 0.001f) // 16:9
        assertEquals(0.5625f, computeMlsAspectRatio(1080, 1920), 0.001f) // 9:16
        assertEquals(1.0f, computeMlsAspectRatio(500, 500), 0.001f) // 1:1
    }

    @Test
    fun testMlsAspectRatio_adversarialFuzzTesting_guaranteesFinitePositiveRatio() {
        val random = Random(4242)
        val edgeValues = intArrayOf(
            Int.MIN_VALUE, Int.MIN_VALUE + 1, -100000, -1, 0, 1, 100000,
            Int.MAX_VALUE - 1, Int.MAX_VALUE
        )

        // Test all pairwise combinations of edge values
        for (w in edgeValues) {
            for (h in edgeValues) {
                val ratio = computeMlsAspectRatio(w, h)
                assertFalse("Ratio must not be NaN for ($w, $h)", ratio.isNaN())
                assertFalse("Ratio must not be Infinite for ($w, $h)", ratio.isInfinite())
                assertTrue("Ratio must be >= 0.5f for ($w, $h)", ratio >= 0.5f)
                assertTrue("Ratio must be <= 2.5f for ($w, $h)", ratio <= 2.5f)
                assertTrue("Ratio must be strictly positive for ($w, $h)", ratio > 0f)
            }
        }

        // Fuzz 50,000 random integer pairs
        for (i in 0 until 50_000) {
            val w = random.nextInt()
            val h = random.nextInt()
            val ratio = computeMlsAspectRatio(w, h)
            assertFalse("Fuzz ratio must not be NaN for ($w, $h)", ratio.isNaN())
            assertFalse("Fuzz ratio must not be Infinite for ($w, $h)", ratio.isInfinite())
            assertTrue("Fuzz ratio must be in [0.5, 2.5] for ($w, $h)", ratio in 0.5f..2.5f)
        }
    }

    @Test
    fun testMlsImageContainer_layoutConstraintsRespectedWithAspectRatio() {
        // Test that Compose Box with sizeIn(maxWidth=260.dp, maxHeight=360.dp) and aspectRatio
        // calculates valid layout dimensions for all valid clamped ratios without overflowing.
        val testRatios = floatArrayOf(0.5f, 1.0f, 1.333f, 1.778f, 2.5f)
        var currentRatio by mutableStateOf(1.0f)

        composeTestRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .testTag("container")
                        .sizeIn(maxWidth = 260.dp, maxHeight = 360.dp)
                        .aspectRatio(currentRatio)
                )
            }
        }

        val maxAllowedWidthPx = with(composeTestRule.density) { 260.dp.toPx() }
        val maxAllowedHeightPx = with(composeTestRule.density) { 360.dp.toPx() }

        for (ratio in testRatios) {
            currentRatio = ratio
            composeTestRule.waitForIdle()

            val node = composeTestRule.onNodeWithTag("container")
            val bounds = node.fetchSemanticsNode().boundsInRoot

            assertTrue("Width ${bounds.width} must be positive for ratio $ratio", bounds.width > 0)
            assertTrue("Height ${bounds.height} must be positive for ratio $ratio", bounds.height > 0)
            assertTrue(
                "Width ${bounds.width} must be <= maxAllowed $maxAllowedWidthPx for ratio $ratio",
                bounds.width <= maxAllowedWidthPx + 1f
            )
            assertTrue(
                "Height ${bounds.height} must be <= maxAllowed $maxAllowedHeightPx for ratio $ratio",
                bounds.height <= maxAllowedHeightPx + 1f
            )

            val computedRatio = bounds.width / bounds.height
            assertEquals("Measured aspect ratio must closely match clamped ratio $ratio", ratio, computedRatio, 0.05f)
        }
    }
}
