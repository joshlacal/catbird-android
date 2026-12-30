package blue.catbird.ui.video

import android.content.Context
import android.os.Build
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.theme.CatbirdTheme
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w360dp-h640dp-xxhdpi", application = android.app.Application::class)
class FeedVideoEmbedRecompositionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createCoordinatorWithMockPlayer(player: ExoPlayer): FeedPlaybackCoordinator {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context).apply { autoplayDisabled = true }
        val coordinator = spyk(FeedPlaybackCoordinator(context, settings, UnconfinedTestDispatcher()))
        every { coordinator.acquirePlayer(any(), any(), any()) } returns player
        every { coordinator.releasePlayer(any()) } just Runs
        every { coordinator.reportVisibility(any(), any(), any(), any()) } just Runs
        every { coordinator.reportGone(any()) } just Runs
        return coordinator
    }

    private fun createControllablePlayer(
        durationProvider: () -> Long,
        positionProvider: () -> Long,
        listeners: MutableList<Player.Listener>,
    ): ExoPlayer =
        mockk<ExoPlayer>(relaxed = true).apply {
            every { applicationLooper } returns Looper.getMainLooper()
            every { duration } answers { durationProvider() }
            every { currentPosition } answers { positionProvider() }
            every { addListener(any()) } answers {
                listeners.add(firstArg())
            }
            every { removeListener(any()) } answers {
                listeners.remove(firstArg())
            }
        }

    private fun setVideoContent(
        coordinator: FeedPlaybackCoordinator,
        items: List<Pair<String, FeedEmbed.Video>>,
        counts: MutableMap<String, Int>,
    ) {
        composeTestRule.setContent {
            CatbirdTheme {
                CompositionLocalProvider(
                    LocalFeedPlaybackCoordinator provides coordinator,
                    LocalFeedVideoEmbedRecompositionObserver provides { observedKey ->
                        counts[observedKey] = (counts[observedKey] ?: 0) + 1
                    },
                ) {
                    Column(modifier = Modifier.width(if (items.size == 1) 320.dp else 120.dp)) {
                        items.forEach { (postUri, video) ->
                            FeedVideoEmbed(
                                video = video,
                                postUri = postUri,
                                coordinator = coordinator,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun setPlaying(
        listeners: List<Player.Listener>,
        playing: Boolean,
    ) {
        composeTestRule.runOnUiThread {
            listeners.toList().forEach { it.onIsPlayingChanged(playing) }
        }
        composeTestRule.waitForIdle()
    }

    private fun sampleVideo(
        playlist: String,
        isGifPresentation: Boolean = false,
    ): FeedEmbed.Video =
        FeedEmbed.Video(
            thumbnail = null,
            playlist = playlist,
            alt = null,
            aspectRatio = 16 to 9,
            isGifPresentation = isGifPresentation,
        )

    @Test
    fun countdownPolling_doesNotRecomposeRootScope_andStopsWhenPaused() {
        var positionMs = 0L
        var positionReads = 0
        val listeners = mutableListOf<Player.Listener>()
        val player = createControllablePlayer({ 10_500L }, { positionReads++.let { positionMs } }, listeners)
        val coordinator = createCoordinatorWithMockPlayer(player)
        val video = sampleVideo("https://example.com/video.m3u8")
        val postUri = "at://did:plc:test/app.bsky.feed.post/1"
        val key = "$postUri/${video.playlist}"
        coordinator.requestActivation(key)

        val counts = mutableMapOf<String, Int>()
        setVideoContent(coordinator, listOf(postUri to video), counts)
        composeTestRule.waitForIdle()
        setPlaying(listeners, true)
        composeTestRule.onNodeWithText("-0:10").assertIsDisplayed()

        val rootCountAfterPlayingStart = counts[key] ?: 0
        listOf(500L to "-0:10", 1_000L to "-0:09", 1_500L to "-0:09", 2_000L to "-0:08").forEach { (pos, label) ->
            positionMs = pos
            composeTestRule.mainClock.advanceTimeBy(500)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText(label).assertIsDisplayed()
        }
        assertEquals(0, (counts[key] ?: 0) - rootCountAfterPlayingStart)

        setPlaying(listeners, false)
        composeTestRule.onNodeWithText("-0:08").assertIsDisplayed()
        val rootCountAfterPause = counts[key] ?: 0
        val readsAfterPause = positionReads

        positionMs = 4_000L
        composeTestRule.mainClock.advanceTimeBy(2_000)
        composeTestRule.waitForIdle()

        assertEquals(0, (counts[key] ?: 0) - rootCountAfterPause)
        assertEquals(readsAfterPause, positionReads)
        composeTestRule.onNodeWithText("-0:08").assertIsDisplayed()
        coordinator.release()
    }

    @Test
    fun pausedSeekAndTimelineChange_refreshesBadgeWithoutPollingOrRootRecomposition() {
        var durationMs = 10_500L
        var positionMs = 0L
        var positionReads = 0
        val listeners = mutableListOf<Player.Listener>()
        val player = createControllablePlayer({ durationMs }, { positionReads++.let { positionMs } }, listeners)
        val coordinator = createCoordinatorWithMockPlayer(player)
        val video = sampleVideo("https://example.com/paused-seek.m3u8")
        val postUri = "at://did:plc:test/app.bsky.feed.post/paused-seek"
        val key = "$postUri/${video.playlist}"
        coordinator.requestActivation(key)

        val counts = mutableMapOf<String, Int>()
        setVideoContent(coordinator, listOf(postUri to video), counts)
        composeTestRule.waitForIdle()
        setPlaying(listeners, true)

        positionMs = 2_000L
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-0:08").assertIsDisplayed()

        setPlaying(listeners, false)
        composeTestRule.onNodeWithText("-0:08").assertIsDisplayed()
        val rootCountAfterPause = counts[key] ?: 0
        val readsAfterPause = positionReads

        // Simulate an explicit seek while paused (e.g. from fullscreen scrub bar sharing the player).
        positionMs = 4_000L
        val oldPosition = mockk<Player.PositionInfo>(relaxed = true)
        val newPosition = mockk<Player.PositionInfo>(relaxed = true)
        composeTestRule.runOnUiThread {
            listeners.toList().forEach {
                it.onPositionDiscontinuity(oldPosition, newPosition, Player.DISCONTINUITY_REASON_SEEK)
            }
        }
        composeTestRule.mainClock.advanceTimeBy(550)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("-0:06").assertIsDisplayed()
        assertEquals(0, (counts[key] ?: 0) - rootCountAfterPause)
        assertEquals(readsAfterPause + 1, positionReads)

        // Confirm periodic polling stays stopped after the paused seek refresh.
        val readsAfterSeek = positionReads
        composeTestRule.mainClock.advanceTimeBy(2_000)
        composeTestRule.waitForIdle()
        assertEquals(readsAfterSeek, positionReads)

        // Simulate a relevant timeline/duration update while paused.
        durationMs = 12_500L
        composeTestRule.runOnUiThread {
            listeners.toList().forEach {
                it.onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
            }
        }
        composeTestRule.mainClock.advanceTimeBy(550)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("-0:08").assertIsDisplayed()
        assertEquals(0, (counts[key] ?: 0) - rootCountAfterPause)
        assertEquals(readsAfterSeek + 1, positionReads)

        val readsAfterTimelineChange = positionReads
        composeTestRule.mainClock.advanceTimeBy(2_000)
        composeTestRule.waitForIdle()
        assertEquals(readsAfterTimelineChange, positionReads)

        // Media3 can also move the position internally or skip silence while playback is paused.
        fun checkDiscontinuity(
            @Player.DiscontinuityReason reason: Int,
            label: String,
        ) {
            val readsBefore = positionReads
            positionMs += 1_000L
            composeTestRule.runOnUiThread {
                listeners.toList().forEach { it.onPositionDiscontinuity(oldPosition, newPosition, reason) }
            }
            composeTestRule.mainClock.advanceTimeBy(1_000)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText(label).assertIsDisplayed()
            assertEquals(readsBefore + 1, positionReads)
            assertEquals(rootCountAfterPause, counts[key])
        }
        checkDiscontinuity(Player.DISCONTINUITY_REASON_INTERNAL, "-0:07")
        checkDiscontinuity(Player.DISCONTINUITY_REASON_SILENCE_SKIP, "-0:06")
        coordinator.release()
    }

    @Test
    fun unknownDuration_hidesBadgeUntilDurationIsPositive() {
        var durationMs = C.TIME_UNSET
        val listeners = mutableListOf<Player.Listener>()
        val player = createControllablePlayer({ durationMs }, { 0L }, listeners)
        val coordinator = createCoordinatorWithMockPlayer(player)
        val video = sampleVideo("https://example.com/unset.m3u8")
        val postUri = "at://did:plc:test/app.bsky.feed.post/unset"
        coordinator.requestActivation("$postUri/${video.playlist}")

        setVideoContent(coordinator, listOf(postUri to video), mutableMapOf())
        composeTestRule.waitForIdle()
        setPlaying(listeners, true)
        composeTestRule.onNodeWithText("-0:15").assertDoesNotExist()

        durationMs = 15_000L
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-0:15").assertIsDisplayed()
        coordinator.release()
    }

    @Test
    fun gifPresentation_omitsRemainingTimeBadgeAndDoesNotPoll() {
        var positionReads = 0
        val listeners = mutableListOf<Player.Listener>()
        val player = createControllablePlayer({ 10_000L }, { positionReads++.let { 0L } }, listeners)
        val coordinator = createCoordinatorWithMockPlayer(player)
        val video = sampleVideo("https://example.com/gif.m3u8", isGifPresentation = true)
        val postUri = "at://did:plc:test/app.bsky.feed.post/gif"
        coordinator.requestActivation("$postUri/${video.playlist}")

        setVideoContent(coordinator, listOf(postUri to video), mutableMapOf())
        composeTestRule.waitForIdle()
        setPlaying(listeners, true)
        composeTestRule.mainClock.advanceTimeBy(2_000)
        composeTestRule.waitForIdle()

        assertEquals(0, positionReads)
        composeTestRule.onNodeWithText("-0:10").assertDoesNotExist()
        coordinator.release()
    }

    @Test
    fun switchingActiveKeyAmongFourEmbeds_doesNotRecomposeInactiveEmbeds() {
        val listeners = mutableListOf<Player.Listener>()
        val player = createControllablePlayer({ 10_000L }, { 0L }, listeners)
        val coordinator = createCoordinatorWithMockPlayer(player)
        val items =
            (1..4).map { idx ->
                "at://did:plc:test/app.bsky.feed.post/$idx" to sampleVideo("https://example.com/video-$idx.m3u8")
            }
        val keys = items.map { (postUri, video) -> "$postUri/${video.playlist}" }

        val counts = mutableMapOf<String, Int>()
        setVideoContent(coordinator, items, counts)
        composeTestRule.waitForIdle()
        val baseline = keys.associateWith { counts[it] ?: 0 }

        listOf(keys[0], keys[1], keys[0]).forEach { targetKey ->
            coordinator.requestActivation(targetKey)
            composeTestRule.waitForIdle()
        }

        assertTrue((counts[keys[0]] ?: 0) > baseline.getValue(keys[0]))
        assertTrue((counts[keys[1]] ?: 0) > baseline.getValue(keys[1]))
        assertEquals(0, (counts[keys[2]] ?: 0) - baseline.getValue(keys[2]))
        assertEquals(0, (counts[keys[3]] ?: 0) - baseline.getValue(keys[3]))
        coordinator.release()
    }

    private fun captionedTracks(): Tracks =
        Tracks(
            listOf(
                Tracks.Group(
                    TrackGroup(Format.Builder().setSampleMimeType(MimeTypes.TEXT_VTT).build()),
                    false,
                    intArrayOf(C.FORMAT_HANDLED),
                    booleanArrayOf(false),
                ),
            ),
        )

    private fun deliverSeek(listeners: List<Player.Listener>) {
        val oldPosition = mockk<Player.PositionInfo>(relaxed = true)
        val newPosition = mockk<Player.PositionInfo>(relaxed = true)
        composeTestRule.runOnUiThread {
            listeners.toList().forEach {
                it.onPositionDiscontinuity(oldPosition, newPosition, Player.DISCONTINUITY_REASON_SEEK)
            }
        }
    }

    @Test
    fun captionsAvailableAndUnavailable_preservesControlsAndIsolatedCountdown() {
        var positionMs = 0L
        var positionReads = 0
        var currentTracks = Tracks.EMPTY
        val listeners = mutableListOf<Player.Listener>()
        val player =
            createControllablePlayer({ 10_500L }, { positionReads++.let { positionMs } }, listeners).apply {
                every { getCurrentTracks() } answers { currentTracks }
            }
        val coordinator = createCoordinatorWithMockPlayer(player)
        val video = sampleVideo("https://example.com/captions-embed.m3u8")
        val postUri = "at://did:plc:test/app.bsky.feed.post/captions"
        val key = "$postUri/${video.playlist}"
        coordinator.requestActivation(key)

        val counts = mutableMapOf<String, Int>()
        setVideoContent(coordinator, listOf(postUri to video), counts)
        composeTestRule.waitForIdle()
        setPlaying(listeners, true)

        // Captions unavailable: CC control hidden, countdown isolated from root.
        composeTestRule.onNodeWithContentDescription("Turn captions on").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Turn captions off").assertDoesNotExist()
        val rootCountWithNoCaptions = counts[key] ?: 0
        positionMs = 1_000L
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-0:09").assertIsDisplayed()
        assertEquals(0, (counts[key] ?: 0) - rootCountWithNoCaptions)

        // Captions become available: CC control appears and toggles persisted preference.
        currentTracks = captionedTracks()
        composeTestRule.runOnUiThread { listeners.toList().forEach { it.onTracksChanged(currentTracks) } }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Turn captions on").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertTrue(coordinator.captionsEnabled.value)
        composeTestRule.onNodeWithContentDescription("Turn captions off").assertIsDisplayed()

        // Countdown ticks and paused seek remain isolated from root with captions enabled.
        val rootCountWithCaptions = counts[key] ?: 0
        positionMs = 2_000L
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-0:08").assertIsDisplayed()
        assertEquals(0, (counts[key] ?: 0) - rootCountWithCaptions)

        setPlaying(listeners, false)
        val rootCountAfterPause = counts[key] ?: 0
        val readsAfterPause = positionReads
        positionMs = 4_000L
        deliverSeek(listeners)
        composeTestRule.mainClock.advanceTimeBy(550)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("-0:06").assertIsDisplayed()
        assertEquals(0, (counts[key] ?: 0) - rootCountAfterPause)
        assertEquals(readsAfterPause + 1, positionReads)
        coordinator.release()
    }
}
