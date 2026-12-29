package blue.catbird.feature.chat.voice

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import blue.catbird.theme.AccentColor
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdGradients
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.DimOnSurface
import blue.catbird.theme.DimOnSurfaceVariant
import blue.catbird.theme.DimSurfaceContainerHigh
import blue.catbird.theme.DimSurfaceContainerLow
import blue.catbird.theme.LightOnSurface
import blue.catbird.theme.LightOnSurfaceVariant
import blue.catbird.theme.LightSurfaceContainerHigh
import blue.catbird.theme.LightSurfaceContainerLow
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.TrueBlackOnSurface
import blue.catbird.theme.TrueBlackOnSurfaceVariant
import blue.catbird.theme.TrueBlackSurfaceContainerHigh
import blue.catbird.theme.TrueBlackSurfaceContainerLow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class VoiceMessageComponentsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleEmbed =
        MLSAudioEmbedData(
            blobId = "blob-1",
            key = "a2V5",
            iv = "aXY=",
            sha256 = "sha",
            contentType = VOICE_CONTENT_TYPE,
            size = 2_048L,
            durationMs = 42_000L,
            waveform = List(30) { idx -> ((idx % 5) + 1) / 5f },
        )

    @Test
    fun `waveform scrubber measures at least 48dp tall with at least 8dp gap from play button`() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                VoiceMessageBubble(
                    embed = sampleEmbed,
                    playbackState = VoicePlaybackState(),
                    isActiveMessage = false,
                    isError = false,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onTogglePlayPause = {},
                    onSeek = {},
                )
            }
        }

        val playBounds = composeTestRule.onNodeWithContentDescription("Play voice message").getUnclippedBoundsInRoot()
        val scrubberNode = composeTestRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        val scrubberBounds = scrubberNode.getUnclippedBoundsInRoot()

        assertTrue("Play button height ${playBounds.height} must be >= 48.dp", playBounds.height >= 48.dp)
        assertTrue("Scrubber height ${scrubberBounds.height} must be >= 48.dp", scrubberBounds.height >= 48.dp)
        val gap = scrubberBounds.left - playBounds.right
        assertTrue("Horizontal gap $gap between play button and waveform must be >= 8.dp", gap >= 8.dp)
    }

    @Test
    fun `talkback setProgress updates playback position and announces elapsed and total time`() {
        var playbackState by mutableStateOf(
            VoicePlaybackState(
                activeMessageId = "msg-1",
                isPlaying = false,
                progress = 0f,
                positionMs = 0L,
                durationMs = 42_000L,
            ),
        )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                VoiceMessageBubble(
                    embed = sampleEmbed,
                    playbackState = playbackState,
                    isActiveMessage = true,
                    isError = false,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onTogglePlayPause = {},
                    onSeek = { progress ->
                        playbackState =
                            playbackState.copy(
                                progress = progress,
                                positionMs = positionMsForProgress(42_000L, progress),
                            )
                    },
                )
            }
        }

        val scrubberNode = composeTestRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        scrubberNode.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        scrubberNode.performSemanticsAction(SemanticsActions.SetProgress) { action ->
            assertTrue(action(0.57f))
        }
        composeTestRule.waitForIdle()

        assertEquals(0.57f, playbackState.progress, 0.001f)
        composeTestRule
            .onNodeWithContentDescription("Voice message playback progress, 0:23 of 0:42")
            .assertExists()
    }

    @Test
    fun `dragging across waveform displays tooltip emits haptics and commits seek on release`() {
        val hapticsRecorded = mutableListOf<HapticFeedbackType>()
        val fakeHaptics =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    hapticsRecorded.add(hapticFeedbackType)
                }
            }
        var committedSeek: Float? = null

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHapticFeedback provides fakeHaptics) {
                    VoiceMessageBubble(
                        embed = sampleEmbed,
                        playbackState = VoicePlaybackState(),
                        isActiveMessage = false,
                        isError = false,
                        contentColor = Color.White,
                        onTogglePlayPause = {},
                        onSeek = { committedSeek = it },
                    )
                }
            }
        }

        val scrubberNode = composeTestRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        scrubberNode.performTouchInput {
            down(Offset(width * 0.1f, centerY))
            moveTo(Offset(width * 0.25f, centerY))
            moveTo(Offset(width * 0.40f, centerY))
            moveTo(Offset(width * 0.57f, centerY))
        }
        composeTestRule.waitForIdle()

        // Tooltip displays elapsed / total during active drag before release.
        composeTestRule.onNodeWithText(" / 0:42", substring = true).assertIsDisplayed()
        assertTrue("Expected haptic ticks during scrub drag, got ${hapticsRecorded.size}", hapticsRecorded.size >= 2)

        scrubberNode.performTouchInput {
            up()
        }
        composeTestRule.waitForIdle()

        assertTrue("Expected seek to commit on release", committedSeek != null)
        assertEquals(0.57f, committedSeek ?: 0f, 0.08f)
    }

    @Test
    fun `tapping inactive waveform commits seek fraction and emits haptic feedback`() {
        var hapticCount = 0
        val fakeHaptics =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    hapticCount++
                }
            }
        var soughtFraction: Float? = null

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHapticFeedback provides fakeHaptics) {
                    VoiceMessageBubble(
                        embed = sampleEmbed,
                        playbackState = VoicePlaybackState(),
                        isActiveMessage = false,
                        isError = false,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        onTogglePlayPause = {},
                        onSeek = { soughtFraction = it },
                    )
                }
            }
        }

        val scrubberNode = composeTestRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        scrubberNode.performTouchInput {
            click(Offset(width * 0.5f, centerY))
        }
        composeTestRule.waitForIdle()

        assertEquals(0.5f, soughtFraction ?: -1f, 0.05f)
        assertEquals(1, hapticCount)
    }

    @Test
    fun `voice recorder bar renders static controls with reduceMotion enabled`() {
        var recorderState by mutableStateOf<VoiceRecordingState>(
            VoiceRecordingState.Recording(
                elapsedMs = 9_000L,
                waveformSamples = listOf(0.2f, 0.6f, 0.9f),
            ),
        )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                ) {
                    VoiceRecorderBar(
                        state = recorderState,
                        onCancel = {},
                        onSend = {},
                    )
                }
            }
        }

        val cancelBounds = composeTestRule.onNodeWithContentDescription("Cancel recording").getUnclippedBoundsInRoot()
        val sendBounds = composeTestRule.onNodeWithContentDescription("Send voice message").getUnclippedBoundsInRoot()
        assertTrue(cancelBounds.height >= 48.dp)
        assertTrue(sendBounds.height >= 48.dp)
        composeTestRule.onNodeWithText("0:09").assertIsDisplayed()

        recorderState = VoiceRecordingState.Processing
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Encrypting voice message…").assertIsDisplayed()
    }

    @Test
    fun `waveform bars and labels meet WCAG contrast across Light Dim and TrueBlack themes`() {
        // Received bubbles (surfaceContainerHigh) across Light, Dim, and True Black.
        val receivedThemes =
            listOf(
                Triple("Light received", LightOnSurface, LightSurfaceContainerHigh),
                Triple("Dim received", DimOnSurface, DimSurfaceContainerHigh),
                Triple("TrueBlack received", TrueBlackOnSurface, TrueBlackSurfaceContainerHigh),
            )
        receivedThemes.forEach { (name, fg, bg) ->
            val inactiveBar = fg.copy(alpha = BUBBLE_INACTIVE_BAR_ALPHA).compositeOver(bg)
            val barContrast = CatbirdGradients.contrastRatio(inactiveBar, bg)
            val labelContrast = CatbirdGradients.contrastRatio(fg, bg)
            assertTrue("$name inactive bar contrast $barContrast < 3.0", barContrast >= 3.0f)
            assertTrue("$name label contrast $labelContrast < 4.5", labelContrast >= 4.5f)
        }

        // Sent bubbles across all accent palettes in Light and Dark modes.
        for (accent in AccentColor.entries) {
            for (darkTheme in listOf(false, true)) {
                val ink = CatbirdGradients.sentBubbleContentColor(accentColor = accent, darkTheme = darkTheme)
                val stops = CatbirdGradients.sentBubbleColors(accentColor = accent, darkTheme = darkTheme)
                stops.forEach { stop ->
                    val inactiveBar = ink.copy(alpha = BUBBLE_INACTIVE_BAR_ALPHA).compositeOver(stop)
                    val barContrast = CatbirdGradients.contrastRatio(inactiveBar, stop)
                    val labelContrast = CatbirdGradients.contrastRatio(ink, stop)
                    assertTrue(
                        "Sent ${accent.name} dark=$darkTheme inactive bar contrast $barContrast < 3.0",
                        barContrast >= 3.0f,
                    )
                    assertTrue(
                        "Sent ${accent.name} dark=$darkTheme label contrast $labelContrast < 4.5",
                        labelContrast >= 4.5f,
                    )
                }
            }
        }

        // Recorder bar inactive waveform bars on surfaceContainerLow across Light, Dim, True Black.
        val recorderThemes =
            listOf(
                Triple(DarkThemeMode.Dim.name, DimOnSurfaceVariant, DimSurfaceContainerLow),
                Triple(DarkThemeMode.TrueBlack.name, TrueBlackOnSurfaceVariant, TrueBlackSurfaceContainerLow),
                Triple("Light", LightOnSurfaceVariant, LightSurfaceContainerLow),
            )
        recorderThemes.forEach { (name, fg, bg) ->
            val inactiveBar = fg.copy(alpha = RECORDER_INACTIVE_BAR_ALPHA).compositeOver(bg)
            val contrast = CatbirdGradients.contrastRatio(inactiveBar, bg)
            assertTrue("Recorder $name inactive bar contrast $contrast < 3.0", contrast >= 3.0f)
        }
    }
}
