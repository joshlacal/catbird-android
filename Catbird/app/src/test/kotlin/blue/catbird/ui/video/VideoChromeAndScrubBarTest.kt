package blue.catbird.ui.video

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import blue.catbird.data.settings.UiPreferences
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.ui.lightbox.computeLightboxDismissTransform
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w360dp-h640dp-xxhdpi", application = android.app.Application::class)
class VideoChromeAndScrubBarTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun formatVideoTime_formatsSecondsMinutesAndHours() {
        assertEquals("0:00", formatVideoTime(0L))
        assertEquals("0:00", formatVideoTime(-5_000L))
        assertEquals("0:42", formatVideoTime(42_000L))
        assertEquals("2:15", formatVideoTime(135_000L))
        assertEquals("1:02:05", formatVideoTime(3_725_000L))
    }

    @Test
    fun videoScrubBar_has48dpHeightTalkBackSemanticsAndDeferredSeekOnDragRelease() {
        val committedSeeks = mutableListOf<Long>()
        val previewPositions = mutableListOf<Long>()
        val scrubbingStates = mutableListOf<Boolean>()

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) {
                Box(modifier = Modifier.size(width = 320.dp, height = 80.dp).background(Color.Black)) {
                    VideoScrubBar(
                        positionMs = 42_000L,
                        durationMs = 135_000L,
                        onSeekFinished = { committedSeeks.add(it) },
                        onScrubPreview = { previewPositions.add(it) },
                        onScrubbingChanged = { scrubbingStates.add(it) },
                    )
                }
            }
        }

        val scrubNode =
            composeTestRule
                .onNodeWithContentDescription("Seek video")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

        scrubNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0:42 of 2:15"))
        scrubNode.assert(
            SemanticsMatcher("Has valid ProgressBarRangeInfo") { node ->
                val info = node.config[SemanticsProperties.ProgressBarRangeInfo]
                info.range == 0f..1f && info.current in 0.30f..0.32f
            },
        )

        // Drag across the rail without releasing yet: seek must be deferred until pointer up.
        scrubNode.performTouchInput {
            down(Offset(width * 0.25f, centerY))
            moveTo(Offset(width * 0.50f, centerY))
            moveTo(Offset(width * 0.75f, centerY))
        }
        composeTestRule.waitForIdle()
        assertTrue("Seek must not commit during drag", committedSeeks.isEmpty())
        assertTrue("Scrub preview must update while dragging", previewPositions.isNotEmpty())
        assertTrue("Scrubbing state must be active", scrubbingStates.lastOrNull() == true)

        // Release pointer: commits a single deferred seek.
        scrubNode.performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        assertEquals("Exactly one deferred seek must commit on release", 1, committedSeeks.size)
        assertTrue("Committed seek must be near 75% of 135s", committedSeeks.first() in 90_000L..115_000L)
        assertEquals(false, scrubbingStates.lastOrNull())

        // TalkBack SetProgress accessibility action commits seek directly.
        scrubNode.performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        composeTestRule.waitForIdle()
        assertEquals(2, committedSeeks.size)
        assertEquals(67_500L, committedSeeks.last())
    }

    @Test
    fun videoFullscreenOverlayChrome_placesAltInTopBarWith8dpGutterAndZeroOverlapWithScrubBar() {
        composeTestRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                uiPreferences = UiPreferences(increaseContrast = true),
            ) {
                Box(modifier = Modifier.size(width = 360.dp, height = 640.dp).background(Color.Black)) {
                    VideoFullscreenOverlayChrome(
                        onDismiss = {},
                        showPipButton = true,
                        onEnterPip = {},
                        alt = "A red fox standing in a sunlit misty forest",
                        showTransportControls = true,
                        isPlaying = true,
                        positionMs = 42_000L,
                        durationMs = 135_000L,
                        muted = false,
                        captionsAvailable = true,
                        showCaptions = true,
                    )
                }
            }
        }

        val closeBounds = composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().getUnclippedBoundsInRoot()
        val altBounds = composeTestRule.onNodeWithText("ALT").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pipBounds = composeTestRule.onNodeWithContentDescription("Picture in Picture").assertIsDisplayed().getUnclippedBoundsInRoot()
        val scrubBounds = composeTestRule.onNodeWithContentDescription("Seek video").assertIsDisplayed().getUnclippedBoundsInRoot()

        // ALT sits in the top chrome bar alongside PiP, well above the bottom scrub bar.
        assertTrue(
            "ALT (bottom=${altBounds.bottom}) must be well above scrub bar (top=${scrubBounds.top})",
            altBounds.bottom < scrubBounds.top,
        )
        assertTrue(
            "ALT (right=${altBounds.right}) and PiP (left=${pipBounds.left}) must have >= 8.dp gutter",
            pipBounds.left - altBounds.right >= 8.dp,
        )
        assertTrue(
            "Close (right=${closeBounds.right}) must not overlap ALT (left=${altBounds.left})",
            closeBounds.right < altBounds.left,
        )

        // All interactive controls reserve >= 48 x 48 dp.
        listOf(
            "Close",
            "Picture in Picture",
            "Rewind 10 seconds",
            "Pause",
            "Fast forward 10 seconds",
            "Mute",
            "Turn captions off",
        ).forEach { desc ->
            composeTestRule
                .onNodeWithContentDescription(desc)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        composeTestRule.onNodeWithContentDescription("Seek video").assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithText("0:42").assertIsDisplayed()
        composeTestRule.onNodeWithText("2:15").assertIsDisplayed()
    }

    @Test
    fun tabletopVideoControls_has8dpHeaderGutterAndDeferredScrubSeek() {
        val player = mockk<Player>(relaxed = true)
        every { player.isPlaying } returns false
        every { player.currentPosition } returns 30_000L
        every { player.duration } returns 120_000L
        every { player.volume } returns 1f

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) {
                Box(modifier = Modifier.size(width = 360.dp, height = 360.dp)) {
                    TabletopVideoControls(
                        player = player,
                        alt = "Tabletop demo video",
                        onClose = {},
                        onEnterPip = {},
                    )
                }
            }
        }

        val pipBounds = composeTestRule.onNodeWithContentDescription("Picture in Picture").assertIsDisplayed().getUnclippedBoundsInRoot()
        val closeBounds = composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Tabletop PiP (right=${pipBounds.right}) and Close (left=${closeBounds.left}) must have >= 8.dp gutter",
            closeBounds.left - pipBounds.right >= 8.dp,
        )

        val scrubNode =
            composeTestRule
                .onNodeWithContentDescription("Seek video")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

        scrubNode.performTouchInput {
            down(Offset(width * 0.2f, centerY))
            moveTo(Offset(width * 0.6f, centerY))
        }
        composeTestRule.waitForIdle()
        verify(exactly = 0) { player.seekTo(any<Long>()) }

        scrubNode.performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()
        verify(exactly = 1) { player.seekTo(any<Long>()) }
    }

    @Test
    fun predictiveBackTransform_scalesAndTranslatesWhenMotionEnabled_andSuppressesUnderReduceMotion() {
        val activeTransform =
            computeLightboxDismissTransform(
                predictiveBackProgress = 0.5f,
                swipeEdge = BackEventCompat.EDGE_LEFT,
                verticalDragOffsetPx = 0f,
                dismissDistancePx = 360f,
                densityScale = 3f,
                reduceMotion = false,
            )
        assertTrue("Active predictive back must scale down", activeTransform.scale < 1f)
        assertTrue("Active predictive back must translate horizontally", activeTransform.translationXPx > 0f)
        assertTrue("Active predictive back must dim scrim", activeTransform.scrimAlpha < 1f)

        val reducedTransform =
            computeLightboxDismissTransform(
                predictiveBackProgress = 0.5f,
                swipeEdge = BackEventCompat.EDGE_LEFT,
                verticalDragOffsetPx = 0f,
                dismissDistancePx = 360f,
                densityScale = 3f,
                reduceMotion = true,
            )
        assertEquals(1f, reducedTransform.scale)
        assertEquals(0f, reducedTransform.translationXPx)
        assertEquals(0f, reducedTransform.translationYPx)
    }
}
