package blue.catbird.ui.adaptive

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class AdaptiveBoundsStressTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. Extreme Constraint Bounds: Zero, Fractional, Infinity, Unspecified
    // =========================================================================

    @Test
    fun adaptiveContentWidth_withZeroWidth_createsModifierSuccessfully() {
        val modifier = Modifier.adaptiveContentWidth(maxWidth = 0.dp)
        assertNotNull(modifier)
        val elements = modifier.foldIn(mutableListOf<Modifier.Element>()) { list, el -> list.apply { add(el) } }
        assertTrue("Expected chained elements for 0.dp width", elements.size >= 3)
    }

    @Test
    fun adaptiveContainerWidth_withZeroWidth_createsModifierSuccessfully() {
        val modifier = Modifier.adaptiveContainerWidth(maxWidth = 0.dp)
        assertNotNull(modifier)
        val elements = modifier.foldIn(mutableListOf<Modifier.Element>()) { list, el -> list.apply { add(el) } }
        assertTrue("Expected chained elements for 0.dp width", elements.size >= 2)
    }

    @Test
    fun adaptiveContentWidth_withFractionalDp_createsModifierSuccessfully() {
        val fractionalWidths = listOf(0.1.dp, 0.5.dp, 123.456.dp, 679.99.dp, 0.0001.dp)
        for (w in fractionalWidths) {
            val modifier = Modifier.adaptiveContentWidth(maxWidth = w)
            assertNotNull("Modifier should not be null for fractional width: $w", modifier)
            val elements = modifier.foldIn(0) { acc, _ -> acc + 1 }
            assertTrue("Expected chained elements for fractional width $w", elements >= 3)
        }
    }

    @Test
    fun adaptiveContainerWidth_withFractionalDp_createsModifierSuccessfully() {
        val fractionalWidths = listOf(0.1.dp, 0.5.dp, 123.456.dp, 679.99.dp, 0.0001.dp)
        for (w in fractionalWidths) {
            val modifier = Modifier.adaptiveContainerWidth(maxWidth = w)
            assertNotNull("Modifier should not be null for fractional width: $w", modifier)
            val elements = modifier.foldIn(0) { acc, _ -> acc + 1 }
            assertTrue("Expected chained elements for fractional width $w", elements >= 2)
        }
    }

    @Test
    fun adaptiveContentWidth_withInfiniteMaxBounds_createsModifierSuccessfully() {
        val modifier = Modifier.adaptiveContentWidth(maxWidth = Dp.Infinity)
        assertNotNull(modifier)
        val elements = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected chained elements for infinite width", elements >= 3)
    }

    @Test
    fun adaptiveContainerWidth_withInfiniteMaxBounds_createsModifierSuccessfully() {
        val modifier = Modifier.adaptiveContainerWidth(maxWidth = Dp.Infinity)
        assertNotNull(modifier)
        val elements = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected chained elements for infinite width", elements >= 2)
    }

    @Test
    fun adaptiveBounds_withUnspecifiedDp_createsModifierSuccessfully() {
        val contentMod = Modifier.adaptiveContentWidth(maxWidth = Dp.Unspecified)
        assertNotNull(contentMod)
        val containerMod = Modifier.adaptiveContainerWidth(maxWidth = Dp.Unspecified)
        assertNotNull(containerMod)
    }

    @Test
    fun adaptiveBounds_withNegativeWidth_enforcesNonNegativeOrAcceptsCoercion() {
        // Compose's widthIn internally checks or coerces constraints.
        // We verify behavior under negative widths (-1.dp, -100.dp):
        // either Compose throws IllegalArgumentException or the modifier chain builds.
        val negativeWidths = listOf((-1).dp, (-10).dp, (-680).dp)
        for (negWidth in negativeWidths) {
            try {
                val mod = Modifier.adaptiveContentWidth(maxWidth = negWidth)
                assertNotNull(mod)
            } catch (e: IllegalArgumentException) {
                // Expected Compose contract failure for negative dimension
                assertTrue("Expected argument validation message", e.message != null)
            }

            try {
                val mod = Modifier.adaptiveContainerWidth(maxWidth = negWidth)
                assertNotNull(mod)
            } catch (e: IllegalArgumentException) {
                // Expected Compose contract failure for negative dimension
                assertTrue("Expected argument validation message", e.message != null)
            }
        }
    }

    // =========================================================================
    // 2. Modifier Chaining: Preservation of Preceding & Succeeding Elements
    // =========================================================================

    @Test
    fun adaptiveContentWidth_preservesPrecedingAndSucceedingModifiers() {
        val precedingTag = "preceding_tag"
        val precedingDescription = "preceding_accessibility_label"
        val succeedingTag = "succeeding_tag"

        val compositeModifier = Modifier
            .testTag(precedingTag)
            .semantics { contentDescription = precedingDescription }
            .padding(16.dp)
            .adaptiveContentWidth(maxWidth = 500.dp, alignment = Alignment.CenterHorizontally)
            .background(Color.Blue)
            .testTag(succeedingTag)

        // Count elements in the chain
        val elementList = compositeModifier.foldIn(mutableListOf<Modifier.Element>()) { list, el ->
            list.apply { add(el) }
        }

        // Must include: testTag, semantics, padding, fillMaxSize, wrapContentWidth, widthIn, background, testTag
        assertTrue("Chained modifier should contain all combined elements", elementList.size >= 8)

        // Verify traversal order via foldOut is consistent
        val reversedCount = compositeModifier.foldOut(0) { _, acc -> acc + 1 }
        assertEquals(elementList.size, reversedCount)
    }

    @Test
    fun adaptiveContainerWidth_preservesPrecedingAndSucceedingModifiers() {
        val precedingTag = "container_preceding"
        val succeedingTag = "container_succeeding"

        val compositeModifier = Modifier
            .testTag(precedingTag)
            .padding(8.dp)
            .adaptiveContainerWidth(maxWidth = 400.dp, alignment = Alignment.Start)
            .padding(4.dp)
            .testTag(succeedingTag)

        val elementList = compositeModifier.foldIn(mutableListOf<Modifier.Element>()) { list, el ->
            list.apply { add(el) }
        }

        assertTrue("Chained container modifier should contain all combined elements", elementList.size >= 6)
    }

    // =========================================================================
    // 3. Semantics and Layout Tree Rendering Under Stress
    // =========================================================================

    @Test
    fun adaptiveContentWidth_inComposeRule_preservesSemanticsAndVisibility() {
        composeTestRule.setContent {
            Box(
                modifier = Modifier
                    .testTag("root_box")
                    .size(1000.dp)
            ) {
                Box(
                    modifier = Modifier
                        .testTag("constrained_content")
                        .adaptiveContentWidth(maxWidth = 400.dp)
                        .semantics { contentDescription = "adaptive_content_desc" }
                ) {
                    Text(text = "Hello Adaptive")
                }
            }
        }

        // Verify node exists, has correct tag, and semantics property is preserved
        val node = composeTestRule.onNodeWithTag("constrained_content")
        node.assertIsDisplayed()

        val semanticsConfig = node.fetchSemanticsNode().config
        val description = semanticsConfig[SemanticsProperties.ContentDescription]
        assertNotNull("Content description must be retained across modifier chaining", description)
        assertEquals("adaptive_content_desc", description?.first())

        composeTestRule.onNodeWithText("Hello Adaptive").assertIsDisplayed()
    }

    @Test
    fun adaptiveContainerWidth_inComposeRule_preservesSemanticsAndVisibility() {
        composeTestRule.setContent {
            Box(
                modifier = Modifier
                    .testTag("container_root")
                    .size(800.dp)
            ) {
                Box(
                    modifier = Modifier
                        .testTag("constrained_container")
                        .adaptiveContainerWidth(maxWidth = 320.dp, alignment = Alignment.CenterHorizontally)
                        .semantics { contentDescription = "adaptive_container_desc" }
                ) {
                    Text(text = "Container Content")
                }
            }
        }

        val node = composeTestRule.onNodeWithTag("constrained_container")
        node.assertIsDisplayed()

        val semanticsConfig = node.fetchSemanticsNode().config
        val description = semanticsConfig[SemanticsProperties.ContentDescription]
        assertNotNull("Content description must be retained across modifier chaining", description)
        assertEquals("adaptive_container_desc", description?.first())

        composeTestRule.onNodeWithText("Container Content").assertIsDisplayed()
    }

    @Test
    fun adaptiveContentWidth_withExtremeAlignmentVariations_preservesLayout() {
        val alignments = listOf(
            Alignment.Start,
            Alignment.CenterHorizontally,
            Alignment.End,
        )

        for (align in alignments) {
            val mod = Modifier.adaptiveContentWidth(maxWidth = 600.dp, alignment = align)
            assertNotNull("Modifier must not be null for alignment: $align", mod)
            val count = mod.foldIn(0) { acc, _ -> acc + 1 }
            assertTrue(count >= 3)
        }
    }
}
