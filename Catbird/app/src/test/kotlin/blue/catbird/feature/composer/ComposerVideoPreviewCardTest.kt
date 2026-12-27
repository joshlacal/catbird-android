package blue.catbird.feature.composer

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import blue.catbird.feature.composer.state.ComposerVideoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerVideoPreviewCardTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createTempThumbnailUri(): String {
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "test_video_thumb.jpg")
        val bmp = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return Uri.fromFile(file).toString()
    }

    @Test
    fun `formatVideoDuration formats mm ss and hides non-positive durations`() {
        assertEquals("", formatVideoDuration(0L))
        assertEquals("", formatVideoDuration(-500L))
        assertEquals("0:24", formatVideoDuration(24_000L))
        assertEquals("1:05", formatVideoDuration(65_000L))
        assertEquals("10:00", formatVideoDuration(600_000L))
    }

    @Test
    fun `video preview card renders thumbnail, duration badge, alt, captions, remove, and interactive play toggle`() {
        var playing by mutableStateOf(false)
        var altClicked = false
        var captionsClicked = false
        var removeClicked = false

        val video =
            ComposerVideoState.Uploading(
                uri = "file:///clip.mp4",
                progress = 0.45f,
                thumbnailUri = createTempThumbnailUri(),
                durationMs = 24_000L,
                width = 1920,
                height = 1080,
            )

        composeTestRule.setContent {
            MaterialTheme {
                ComposerVideoPreviewCard(
                    video = video,
                    requireAltText = false,
                    isPlaybackActive = playing,
                    onTogglePlayback = { playing = !playing },
                    onStopPlayback = { playing = false },
                    onEditAlt = { altClicked = true },
                    onEditCaptions = { captionsClicked = true },
                    onRemove = { removeClicked = true },
                    inlinePlayerContent = { _, _, _, _, _ ->
                        Box(modifier = Modifier.fillMaxSize().testTag("fake_inline_player"))
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag("video_thumbnail").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_duration_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("0:24").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_status_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithText("Uploading 45%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_progress_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_alt_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_caption_badge").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Remove video").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_play_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_play_toggle").assertContentDescriptionEquals("Play video")

        // Toggle inline playback on -> fake player mounts and toggle switches to Pause
        composeTestRule.onNodeWithTag("video_play_toggle").performClick()
        assertTrue(playing)
        composeTestRule.onNodeWithTag("fake_inline_player").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_play_toggle").assertContentDescriptionEquals("Pause video")

        // Toggle mute button
        composeTestRule.onNodeWithContentDescription("Unmute video").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_mute_toggle").performClick()
        composeTestRule.onNodeWithContentDescription("Mute video").assertIsDisplayed()

        // Toggle inline playback off
        composeTestRule.onNodeWithTag("video_play_toggle").performClick()
        assertFalse(playing)

        // Verify ALT, CC, and Remove callbacks
        composeTestRule.onNodeWithTag("video_alt_badge").performClick()
        assertTrue(altClicked)

        composeTestRule.onNodeWithTag("video_caption_badge").performClick()
        assertTrue(captionsClicked)

        composeTestRule.onNodeWithTag("video_remove_button").performClick()
        assertTrue(removeClicked)
    }

    @Test
    fun `missing thumbnail degrades gracefully to dark placeholder`() {
        val video = ComposerVideoState.Idle(uri = "file:///clip.mp4", thumbnailUri = null, durationMs = 0L)

        composeTestRule.setContent {
            MaterialTheme {
                ComposerVideoPreviewCard(
                    video = video,
                    requireAltText = false,
                    isPlaybackActive = false,
                    onTogglePlayback = {},
                    onStopPlayback = {},
                    onEditAlt = {},
                    onEditCaptions = {},
                    onRemove = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("video_thumbnail_placeholder").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_play_toggle").assertIsDisplayed()
    }
}
