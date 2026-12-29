package blue.catbird.feature.composer

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.LocalAccessibilityPreferences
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
    fun `formatVideoTimecode and formatVideoTimecodeLabel format elapsed and total timecodes`() {
        assertEquals("0:00", formatVideoTimecode(0L))
        assertEquals("0:00", formatVideoTimecode(-100L))
        assertEquals("0:14", formatVideoTimecode(14_000L))
        assertEquals("0:42", formatVideoTimecodeLabel(elapsedMs = 0L, durationMs = 42_000L, showElapsed = false))
        assertEquals("0:14 / 0:42", formatVideoTimecodeLabel(elapsedMs = 14_000L, durationMs = 42_000L, showElapsed = true))
        assertEquals("", formatVideoTimecodeLabel(elapsedMs = 0L, durationMs = 0L, showElapsed = true))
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
        composeTestRule.onNodeWithTag("video_scrubber").assertIsDisplayed()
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
        composeTestRule.onNodeWithText("0:00 / 0:24").assertIsDisplayed()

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
    fun `scrubber TalkBack setProgress seeks player and updates tabular timecode`() {
        val seekedFractions = mutableListOf<Float>()
        val video =
            ComposerVideoState.Idle(
                uri = "file:///sunset.mp4",
                thumbnailUri = createTempThumbnailUri(),
                durationMs = 42_000L,
            )

        composeTestRule.setContent {
            MaterialTheme {
                ComposerVideoPreviewCard(
                    video = video,
                    requireAltText = false,
                    isPlaybackActive = true,
                    onTogglePlayback = {},
                    onStopPlayback = {},
                    onEditAlt = {},
                    onEditCaptions = {},
                    onRemove = {},
                    onSeekToFraction = { seekedFractions += it },
                    inlinePlayerContent = { _, _, _, _, _ ->
                        Box(modifier = Modifier.fillMaxSize().testTag("fake_inline_player"))
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag("video_scrubber").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("video_scrubber").performSemanticsAction(SemanticsActions.SetProgress) {
            it(14f / 42f)
        }
        composeTestRule.waitForIdle()
        assertTrue("Expected seek callback from TalkBack setProgress", seekedFractions.isNotEmpty())
        assertEquals(14f / 42f, seekedFractions.last(), 0.01f)
        composeTestRule.onNodeWithText("0:14 / 0:42").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_scrubber").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(current = 14f / 42f, range = 0f..1f),
            ),
        )
    }

    @Test
    fun `scrubber tap and horizontal drag seek without snapping back during gesture`() {
        val seekedFractions = mutableListOf<Float>()
        var emitProgress: ((Float) -> Unit)? = null
        val video =
            ComposerVideoState.Idle(
                uri = "file:///sunset.mp4",
                thumbnailUri = createTempThumbnailUri(),
                durationMs = 42_000L,
            )

        composeTestRule.setContent {
            MaterialTheme {
                ComposerVideoPreviewCard(
                    video = video,
                    requireAltText = false,
                    isPlaybackActive = true,
                    onTogglePlayback = {},
                    onStopPlayback = {},
                    onEditAlt = {},
                    onEditCaptions = {},
                    onRemove = {},
                    onSeekToFraction = { seekedFractions += it },
                    inlinePlayerContent = { _, _, onProgress, _, _ ->
                        emitProgress = onProgress
                        Box(modifier = Modifier.fillMaxSize().testTag("fake_inline_player"))
                    },
                )
            }
        }

        // Tap near the midpoint -> seeks to ~0.5
        composeTestRule.onNodeWithTag("video_scrubber").performTouchInput {
            click(Offset(centerX, centerY))
        }
        composeTestRule.waitForIdle()
        assertEquals(0.5f, seekedFractions.last(), 0.05f)
        composeTestRule.onNodeWithText("0:21 / 0:42").assertIsDisplayed()

        // Horizontal drag emits seeks and ignores stale polling while finger is down
        val countBeforeDrag = seekedFractions.size
        composeTestRule.onNodeWithTag("video_scrubber").performTouchInput {
            down(Offset(width * 0.25f, centerY))
            moveTo(Offset(width * 0.75f, centerY))
        }
        composeTestRule.runOnIdle { emitProgress?.invoke(0.05f) }
        composeTestRule.waitForIdle()
        assertTrue("Drag should emit seek callbacks", seekedFractions.size > countBeforeDrag)
        assertTrue("Scrub position should not snap back to stale poll", seekedFractions.last() > 0.5f)
        composeTestRule.onNodeWithTag("video_scrubber").performTouchInput { up() }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("video_scrubber").performTouchInput {
            swipeRight(startX = width * 0.2f, endX = width * 0.9f)
        }
        composeTestRule.waitForIdle()
        assertTrue("Swipe right should seek toward end", seekedFractions.last() > 0.7f)
    }

    @Test
    fun `status overlay renders determinate wavy ring for transfers, static ring under reduce motion, and indeterminate for processing`() {
        var videoState: ComposerVideoState by mutableStateOf(
            ComposerVideoState.Uploading(
                uri = "file:///clip.mp4",
                progress = 0.64f,
                durationMs = 42_000L,
            ),
        )
        var reduceMotion by mutableStateOf(false)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = reduceMotion),
            ) {
                MaterialTheme {
                    ComposerVideoPreviewCard(
                        video = videoState,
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
        }

        // Uploading with motion enabled -> determinate wavy ring
        composeTestRule.onNodeWithText("Uploading 64%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_status_progress_wavy", useUnmergedTree = true).assertIsDisplayed()

        // Transcoding with motion enabled -> determinate wavy ring
        videoState = ComposerVideoState.Transcoding(uri = "file:///clip.mp4", progress = 0.48f, durationMs = 42_000L)
        composeTestRule.onNodeWithText("Transcoding 48%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_status_progress_wavy", useUnmergedTree = true).assertIsDisplayed()

        // Reduce Motion enabled -> static determinate ring
        reduceMotion = true
        composeTestRule.onNodeWithTag("video_status_progress_static", useUnmergedTree = true).assertIsDisplayed()

        // Processing -> indeterminate progress
        videoState = ComposerVideoState.Processing(uri = "file:///clip.mp4", jobId = "job-1", progress = 0f, durationMs = 42_000L)
        composeTestRule.onNodeWithText("Processing...").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_status_progress_indeterminate", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `bottom right controls maintain 8dp gutter and 48dp touch targets clear of scrub rail`() {
        val video =
            ComposerVideoState.Idle(
                uri = "file:///clip.mp4",
                durationMs = 42_000L,
            )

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

        val muteBounds = composeTestRule.onNodeWithTag("video_mute_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        val durationBounds = composeTestRule.onNodeWithTag("video_duration_badge").assertIsDisplayed().getUnclippedBoundsInRoot()
        val scrubberBounds = composeTestRule.onNodeWithTag("video_scrubber").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("Mute width >= 48dp, was ${muteBounds.width}", muteBounds.width >= 47.9.dp)
        assertTrue("Mute height >= 48dp, was ${muteBounds.height}", muteBounds.height >= 47.9.dp)
        assertTrue("Scrubber height >= 48dp, was ${scrubberBounds.height}", scrubberBounds.height >= 47.9.dp)
        val gutter = durationBounds.left - muteBounds.right
        assertTrue("Mute-to-duration gutter >= 8dp, was $gutter", gutter >= 7.9.dp)
        assertTrue(
            "Mute control should sit above scrubber without overlap: muteBottom=${muteBounds.bottom}, scrubberTop=${scrubberBounds.top}",
            scrubberBounds.top >= muteBounds.bottom - 0.5.dp,
        )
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
