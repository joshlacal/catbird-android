package blue.catbird.ui.adaptive

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBoundsTest {

    @Test
    fun adaptiveDimensions_definesCanonicalBounds() {
        assertEquals(680.dp, AdaptiveDimensions.MaxContentWidth)
        assertEquals(560.dp, AdaptiveDimensions.MaxDialogWidth)
        assertEquals(640.dp, AdaptiveDimensions.MaxSheetWidth)
        assertEquals(480.dp, AdaptiveDimensions.MaxSingleImageHeight)
    }

    @Test
    fun adaptiveSheetWidth_createsChainedModifier() {
        val modifier = Modifier.adaptiveSheetWidth()
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 3)
    }

    @Test
    fun adaptiveDialogWidth_createsChainedModifier() {
        val modifier = Modifier.adaptiveDialogWidth()
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 3)
    }

    @Test
    fun adaptiveSingleImageBounds_createsChainedModifier() {
        val modifier = Modifier.adaptiveSingleImageBounds()
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 2)
    }

    @Test
    fun adaptiveContentWidth_createsChainedModifier() {
        val modifier = Modifier.adaptiveContentWidth()
        assertNotNull(modifier)
        // Ensure modifier contains chained elements
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 3)
    }

    @Test
    fun adaptiveContentWidth_withCustomParameters_createsModifier() {
        val customWidth = 720.dp
        val modifier = Modifier.adaptiveContentWidth(
            maxWidth = customWidth,
            alignment = Alignment.Start,
        )
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 3)
    }

    @Test
    fun adaptiveContainerWidth_createsChainedModifier() {
        val modifier = Modifier.adaptiveContainerWidth()
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 2)
    }

    @Test
    fun adaptiveContainerWidth_withCustomWidth_createsModifier() {
        val customWidth = 480.dp
        val modifier = Modifier.adaptiveContainerWidth(
            maxWidth = customWidth,
            alignment = Alignment.End,
        )
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue("Expected modifier chain with multiple layout elements", elementCount >= 2)
    }
}

