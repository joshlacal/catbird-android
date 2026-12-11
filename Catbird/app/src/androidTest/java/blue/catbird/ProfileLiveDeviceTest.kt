package blue.catbird

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.profile.live.LiveEditorState
import blue.catbird.feature.profile.live.LiveStatusEditor
import blue.catbird.feature.profile.live.RecordingListState
import blue.catbird.feature.profile.live.StreamRecording
import blue.catbird.feature.profile.live.StreamplaceRepository
import blue.catbird.feature.profile.live.StreamplaceVideoList
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.video.FeedPlaybackCoordinator
import blue.catbird.ui.video.VideoFullscreenDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class ProfileLiveDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun editorValidatesLinkAndPublishesSelectedDuration() {
        var saved: Pair<String, Int>? = null
        ui.setContent {
            CatbirdTheme { LiveStatusEditor(LiveEditorState(loading = false), { url, duration -> saved = url to duration }, {}, {}) }
        }
        ui.onNodeWithText("Go live").assertIsNotEnabled()
        ui.onNodeWithText("Stream link").performTextInput("https://stream.place/catbird")
        ui.onNodeWithText("2 h").performClick()
        ui.onNodeWithText("Go live").assertIsEnabled()
        captureExpressiveScreen("profile-live-editor", ui.onRoot())
        ui.onNodeWithText("Go live").performClick()
        ui.runOnIdle { assertEquals("https://stream.place/catbird" to 120, saved) }
    }

    @Test fun streamplaceOpensSelectedRecordingAndPaginates() {
        val video = StreamRecording("at://did:plc:fixture/place.stream.video/3lq", "Fledglings at dusk", "Marsh field notes", 61, null)
        var opened: StreamRecording? = null
        var pages = 0
        ui.setContent {
            CatbirdTheme { StreamplaceVideoList(RecordingListState(listOf(video), "next", loaded = true), { pages++ }, {}) { opened = it } }
        }
        ui.onNodeWithText(video.title).assertIsDisplayed().performClick()
        ui.onNodeWithText("Load more videos").performClick()
        captureExpressiveScreen("profile-streamplace-videos", ui.onRoot())
        ui.runOnIdle {
            assertEquals(video, opened)
            assertEquals(1, pages)
        }
    }

    @Test fun publicStreamplaceRecordingRendersFirstFrame() {
        val did = InstrumentationRegistry.getArguments().getString("streamplaceFixtureDid").orEmpty()
        assumeTrue("Requires a public profile with a playable recording", did.isNotBlank())
        val page =
            runBlocking(Dispatchers.IO) {
                withTimeout(45_000) { StreamplaceRepository(Json { ignoreUnknownKeys = true }).page(did, null) }
            }
        val recording = page.rows.first()
        val firstFrame = AtomicBoolean()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ui.setContent {
            CatbirdTheme {
                var playing by remember { mutableStateOf<StreamRecording?>(null) }
                StreamplaceVideoList(RecordingListState(listOf(recording), loaded = true), {}, {}) { playing = it }
                playing?.let { video ->
                    val coordinator = remember { FeedPlaybackCoordinator(context, SettingsRepository(context)) }
                    DisposableEffect(video.uri) {
                        val player = coordinator.acquirePlayer(video.uri, video.playlist, MimeTypes.APPLICATION_M3U8)
                        val listener =
                            object : Player.Listener {
                                override fun onRenderedFirstFrame() {
                                    firstFrame.set(true)
                                }
                            }
                        player.addListener(listener)
                        onDispose {
                            player.removeListener(listener)
                            coordinator.release()
                        }
                    }
                    VideoFullscreenDialog(
                        playerKey = video.uri,
                        mediaUri = video.playlist,
                        alt = video.title,
                        coordinator = coordinator,
                        mimeType = MimeTypes.APPLICATION_M3U8,
                        onDismiss = { playing = null },
                    )
                }
            }
        }
        ui.onNodeWithText(recording.title).performClick()
        ui.waitUntil(45_000) { firstFrame.get() }
        captureExpressiveScreen("profile-public-streamplace-playback", ui.onNodeWithContentDescription(recording.title))
        ui.onNodeWithContentDescription("Close").performClick()
        ui.onNodeWithText(recording.title).assertIsDisplayed()
    }
}
