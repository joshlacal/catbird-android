package blue.catbird.ui.video

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import io.mockk.mockk
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w360dp-h640dp-xxhdpi")
class VideoCaptionControlsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun inlineBottomEndControls_hidesCaptionsWhenUnavailable() {
        composeTestRule.setContent {
            MaterialTheme {
                FeedVideoBottomEndControls(
                    muted = true,
                    captionsAvailable = false,
                    captionsEnabled = false,
                    onToggleMute = {},
                    onToggleCaptions = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Turn captions on").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Turn captions off").assertDoesNotExist()
        composeTestRule
            .onNodeWithContentDescription("Unmute")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun inlineBottomEndControls_showsAccessibleCaptionsToggleWhenAvailable() {
        var captionsEnabled by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                FeedVideoBottomEndControls(
                    muted = true,
                    captionsAvailable = true,
                    captionsEnabled = captionsEnabled,
                    onToggleMute = {},
                    onToggleCaptions = { captionsEnabled = !captionsEnabled },
                )
            }
        }

        composeTestRule
            .onNodeWithContentDescription("Turn captions on")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(captionsEnabled)
        composeTestRule
            .onNodeWithContentDescription("Turn captions off")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun tabletopVideoControls_hidesCaptionsWhenUnavailableAndTogglesWhenAvailable() {
        val fakePlayer = mockk<Player>(relaxed = true)
        var captionsAvailable by mutableStateOf(false)
        var captionsEnabled by mutableStateOf(false)

        composeTestRule.setContent {
            MaterialTheme {
                TabletopVideoControls(
                    player = fakePlayer,
                    alt = "Demo clip",
                    onClose = {},
                    onEnterPip = {},
                    captionsAvailable = captionsAvailable,
                    captionsEnabled = captionsEnabled,
                    onToggleCaptions = { captionsEnabled = !captionsEnabled },
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Turn captions on").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Turn captions off").assertDoesNotExist()

        captionsAvailable = true
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithContentDescription("Turn captions on")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(captionsEnabled)
        composeTestRule
            .onNodeWithContentDescription("Turn captions off")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }
}
