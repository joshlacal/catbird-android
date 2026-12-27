package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxOverlay
import blue.catbird.ui.lightbox.LightboxRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaDescriptionJourneyTest {
    @get:Rule val compose = createComposeRule()

    private class TestClipboard : Clipboard {
        private var entry: ClipEntry? = null

        override suspend fun getClipEntry(): ClipEntry? = entry

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            entry = clipEntry
        }

        fun text(): String? {
            val data = entry?.clipData ?: return null
            return data.getItemAt(0).text?.toString()
        }
    }

    @Test
    fun readerFollowsCurrentPhotoAndHidesForBlankDescriptions() {
        val packageName = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val uri = "android.resource://$packageName/${R.drawable.bird_companion_curious}"
        val first = "A blue bird tilts its head to one side."
        val second =
            "A close-up of the same blue bird. " +
                "Pale feathers surround its eyes. Its beak is slightly open. ".repeat(22) +
                "A small feather curls over the top of its head."
        val request = LightboxRequest(listOf(first, second, "   ").map { LightboxImage(uri, null, it) }, 0)
        val clipboard = TestClipboard()
        var closed = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.6f)) {
                CatbirdTheme(dynamicColor = false, darkTheme = true) {
                    CompositionLocalProvider(LocalClipboard provides clipboard) {
                        LightboxOverlay(request, { closed++ }, {}, {})
                    }
                }
            }
        }
        val read = compose.onNodeWithText("Read description")
        read.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("description-image", compose.onRoot())
        read.performClick()
        compose.onNodeWithText(first).assertIsDisplayed()
        closeReader()
        compose.onRoot().performTouchInput { swipeLeft() }
        read.performClick()
        compose.onNodeWithText(first).assertDoesNotExist()
        val body = compose.onNodeWithText(second)
        body.assertIsDisplayed()
        captureExpressiveScreen("description-large", compose.onNode(isDialog()))
        body.performTouchInput { swipeUp() }
        compose.onNodeWithText("Copy").performClick()
        compose.runOnIdle { assertEquals(second, clipboard.text()) }
        captureExpressiveScreen("description-scrolled", compose.onNode(isDialog()))
        closeReader(copied = true)
        compose.onRoot().performTouchInput { swipeLeft() }
        read.assertDoesNotExist()
        compose.onNodeWithContentDescription("Image 3 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Image 3 of 3. No description provided.").assertIsDisplayed()
        captureExpressiveScreen("description-blank", compose.onRoot())
        compose.onRoot().performTouchInput { swipeRight() }
        read.performClick()
        body.assertIsDisplayed()
        closeReader()
        compose.runOnIdle { assertEquals(0, closed) }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun feedBadgeOpensTheSameReader() {
        val description = "A small blue bird with a grey chest."
        compose.setContent {
            CatbirdTheme(dynamicColor = false, darkTheme = false) {
                Surface {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AltBadge(description, large = true)
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("View image description").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText(description).assertIsDisplayed()
        captureExpressiveScreen("description-feed", compose.onNode(isDialog()))
        closeReader()
    }

    private fun closeReader(copied: Boolean = false) {
        val copy = compose.onNodeWithText(if (copied) "Copied" else "Copy")
        copy.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val close = compose.onNodeWithText("Close")
        close.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }
}
