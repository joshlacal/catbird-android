package blue.catbird.feature.starterpacks

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    application = android.app.Application::class,
    qualifiers = "w390dp-h844dp-xhdpi",
)
class StarterPackQrDialogTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun starterPackQrDialog_dimTheme_rendersWhiteQuietZoneSelectableUrlAndWorkingActions() {
        verifyStarterPackQrDialog(DarkThemeMode.Dim)
    }

    @Test
    fun starterPackQrDialog_trueBlackTheme_rendersWhiteQuietZoneSelectableUrlAndWorkingActions() {
        verifyStarterPackQrDialog(DarkThemeMode.TrueBlack)
    }

    private fun verifyStarterPackQrDialog(darkThemeMode: DarkThemeMode) {
        val packName = "Photography & Birding"
        val shareUrl = "https://bsky.app/starter-pack/catbird.blue/3k9x"
        var copied = false
        var savedBitmap: Bitmap? = null
        var sharedBitmap: Bitmap? = null
        var dismissed = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = darkThemeMode) {
                StarterPackQrDialog(
                    packName = packName,
                    shareUrl = shareUrl,
                    onDismiss = { dismissed = true },
                    onCopyLink = { copied = true },
                    onSaveQr = { savedBitmap = it },
                    onShareQr = { sharedBitmap = it },
                )
            }
        }

        composeTestRule.onNodeWithText(packName).assertIsDisplayed()
        composeTestRule.onNodeWithText(shareUrl).assertIsDisplayed()

        val quietZoneBounds = composeTestRule.onNodeWithTag("starter_pack_qr_quiet_zone").assertIsDisplayed().getUnclippedBoundsInRoot()
        val qrImageBounds = composeTestRule.onNodeWithTag("starter_pack_qr_image").assertIsDisplayed().getUnclippedBoundsInRoot()

        // Quiet-zone white container must provide unclipped 16dp padding around all four edges of the QR bitmap.
        assertTrue(
            "Left white padding (${qrImageBounds.left - quietZoneBounds.left}) must be >= 15.dp",
            qrImageBounds.left - quietZoneBounds.left >= 15.dp,
        )
        assertTrue(
            "Right white padding (${quietZoneBounds.right - qrImageBounds.right}) must be >= 15.dp",
            quietZoneBounds.right - qrImageBounds.right >= 15.dp,
        )
        assertTrue(
            "Top white padding (${qrImageBounds.top - quietZoneBounds.top}) must be >= 15.dp",
            qrImageBounds.top - quietZoneBounds.top >= 15.dp,
        )
        assertTrue(
            "Bottom white padding (${quietZoneBounds.bottom - qrImageBounds.bottom}) must be >= 15.dp",
            quietZoneBounds.bottom - qrImageBounds.bottom >= 15.dp,
        )

        // Copy link action meets >= 48dp touch target and triggers callback.
        val copyButton = composeTestRule.onNodeWithContentDescription("Copy link").assertIsDisplayed()
        val copyBounds = copyButton.getUnclippedBoundsInRoot()
        assertTrue("Copy link width (${copyBounds.right - copyBounds.left}) >= 48.dp", copyBounds.right - copyBounds.left >= 48.dp)
        assertTrue("Copy link height (${copyBounds.bottom - copyBounds.top}) >= 48.dp", copyBounds.bottom - copyBounds.top >= 48.dp)
        copyButton.performClick()
        assertTrue("Copy link callback must run", copied)

        // Save action exports a black-on-white QR bitmap with white quiet-zone corners intact.
        composeTestRule.onNodeWithText("Save").assertIsDisplayed().performClick()
        val saved = savedBitmap
        assertNotNull("Save callback must receive QR bitmap", saved)
        assertEquals(Color.WHITE, saved!!.getPixel(0, 0))
        assertEquals(Color.WHITE, saved.getPixel(saved.width - 1, saved.height - 1))

        // Share action exports a black-on-white QR bitmap with white quiet-zone corners intact.
        composeTestRule.onNodeWithText("Share").assertIsDisplayed().performClick()
        val shared = sharedBitmap
        assertNotNull("Share callback must receive QR bitmap", shared)
        assertEquals(Color.WHITE, shared!!.getPixel(0, 0))
        assertEquals(Color.WHITE, shared.getPixel(shared.width - 1, shared.height - 1))

        // Close button dismisses the dialog.
        composeTestRule.onNodeWithText("Close").assertIsDisplayed().performClick()
        assertTrue("Close button must dismiss dialog", dismissed)
    }
}
