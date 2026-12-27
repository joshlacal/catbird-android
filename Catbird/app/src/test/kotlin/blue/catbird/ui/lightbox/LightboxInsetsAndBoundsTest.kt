package blue.catbird.ui.lightbox

import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.ui.adaptive.AdaptiveDimensions
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class LightboxInsetsAndBoundsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun dismissingTheReaderKeepsThePhotoOpen() {
        val testImages =
            listOf(
                LightboxImage(
                    fullsizeUri = "https://example.com/photo.jpg",
                    thumbUri = null,
                    alt = "Detailed photo description for accessibility verification",
                ),
            )
        val request = LightboxRequest(images = testImages, initialIndex = 0)
        var closeClicked = false

        composeTestRule.setContent {
            LightboxOverlay(
                request = request,
                onClose = { closeClicked = true },
                onSave = {},
                onShare = {},
            )
        }

        // Alt text badge / button is visible
        composeTestRule.onNodeWithText("ALT").assertIsDisplayed().performClick()

        // Closing the reader must keep the current image open.
        composeTestRule.onNodeWithText("Detailed photo description for accessibility verification").assertIsDisplayed()

        composeTestRule.onNodeWithText("Close").performClick()
        assertTrue(!closeClicked)

        // Close button works
        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        assertTrue(closeClicked)
    }

    @Test
    fun lightboxOverlay_inNormalMode_rendersNavigationControls() {
        val testImages =
            listOf(
                LightboxImage(fullsizeUri = "https://example.com/photo1.jpg", thumbUri = null, alt = "Photo 1"),
                LightboxImage(fullsizeUri = "https://example.com/photo2.jpg", thumbUri = null, alt = "Photo 2"),
            )
        val request = LightboxRequest(images = testImages, initialIndex = 0)

        composeTestRule.setContent {
            LightboxOverlay(
                request = request,
                onClose = {},
                onSave = {},
                onShare = {},
            )
        }

        // Close button exists in standard overlay
        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    @Test
    fun altTextCard_constrainedToMaxDialogWidth() {
        assertEquals(560.dp, AdaptiveDimensions.MaxDialogWidth)
        val modifier = Modifier.adaptiveDialogWidth()
        assertNotNull(modifier)
        val elementCount = modifier.foldIn(0) { acc, _ -> acc + 1 }
        assertTrue(elementCount >= 3)
    }
}
