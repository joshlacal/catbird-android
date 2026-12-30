package blue.catbird.ui.video

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FeedPlaybackCoordinatorTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var settings: SettingsRepository

    @Before
    fun setUp() {
        context
            .getSharedPreferences("catbird_settings", 0)
            .edit()
            .clear()
            .commit()
        settings = SettingsRepository(context)
    }

    @Test
    fun mostCentralVisibleVideo_becomesActive() =
        runTest {
            val testDispatcher = StandardTestDispatcher(testScheduler)
            settings.autoplayDisabled = false
            val coordinator = FeedPlaybackCoordinator(context, settings, testDispatcher)

            coordinator.reportVisibility("a", 0.9f, 400f)
            coordinator.reportVisibility("b", 1.0f, 80f)
            testScheduler.advanceTimeBy(150)

            assertEquals("b", coordinator.activeKey.value)

            coordinator.reportGone("b")
            testScheduler.advanceTimeBy(150)

            assertEquals("a", coordinator.activeKey.value)
            coordinator.release()
        }

    @Test
    fun autoplayDisabled_requiresExplicitActivation() =
        runTest {
            val testDispatcher = StandardTestDispatcher(testScheduler)
            settings.autoplayDisabled = true
            val coordinator = FeedPlaybackCoordinator(context, settings, testDispatcher)

            coordinator.reportVisibility("a", 1.0f, 0f)
            testScheduler.advanceTimeBy(150)

            assertNull(coordinator.activeKey.value)

            coordinator.requestActivation("a")
            assertEquals("a", coordinator.activeKey.value)
            coordinator.release()
        }

    @Test
    fun newestVisiblePostWinsUntilTheManuallyPlayedVideoLeavesTheViewport() =
        runTest {
            settings.autoplayDisabled = false
            val coordinator = FeedPlaybackCoordinator(context, settings, StandardTestDispatcher(testScheduler))
            val older = Instant.parse("2026-10-01T10:00:00Z")
            val newer = older.plusSeconds(60)

            coordinator.reportVisibility("old", 1f, 0f, older)
            coordinator.reportVisibility("new", 0.6f, 200f, newer)
            testScheduler.advanceTimeBy(150)
            assertEquals("new", coordinator.activeKey.value)

            coordinator.requestActivation("old")
            coordinator.reportVisibility("new", 1f, 0f, newer)
            testScheduler.advanceTimeBy(150)
            assertEquals("old", coordinator.activeKey.value)

            coordinator.reportVisibility("old", 0f, 500f, older)
            testScheduler.advanceTimeBy(150)
            assertEquals("new", coordinator.activeKey.value)

            coordinator.reportVisibility("new", 0.49f, 300f, newer)
            testScheduler.advanceTimeBy(150)
            assertNull(coordinator.activeKey.value)
            coordinator.release()
        }

    @Test
    fun isActiveFlow_emitsOnlyWhenKeyActiveStateChanges() =
        runTest {
            settings.autoplayDisabled = false
            val coordinator = FeedPlaybackCoordinator(context, settings, StandardTestDispatcher(testScheduler))
            val aEmissions = mutableListOf<Boolean>()
            val bEmissions = mutableListOf<Boolean>()
            val cEmissions = mutableListOf<Boolean>()

            val collectorDispatcher = UnconfinedTestDispatcher(testScheduler)
            backgroundScope.launch(collectorDispatcher) { coordinator.isActiveFlow("a").collect(aEmissions::add) }
            backgroundScope.launch(collectorDispatcher) { coordinator.isActiveFlow("b").collect(bEmissions::add) }
            backgroundScope.launch(collectorDispatcher) { coordinator.isActiveFlow("c").collect(cEmissions::add) }

            assertEquals(listOf(false), aEmissions)
            assertEquals(listOf(false), bEmissions)
            assertEquals(listOf(false), cEmissions)

            // Election 1: "a" becomes active
            coordinator.reportVisibility("a", 1.0f, 50f)
            coordinator.reportVisibility("b", 0.8f, 300f)
            coordinator.reportVisibility("c", 0.6f, 500f)
            testScheduler.advanceTimeBy(150)

            assertEquals(listOf(false, true), aEmissions)
            assertEquals(listOf(false), bEmissions)
            assertEquals(listOf(false), cEmissions)

            // Election 2: "a" leaves, "b" becomes active; "c" remains inactive with no emission
            coordinator.reportVisibility("a", 0.2f, 400f)
            coordinator.reportVisibility("b", 1.0f, 40f)
            testScheduler.advanceTimeBy(150)

            assertEquals(listOf(false, true, false), aEmissions)
            assertEquals(listOf(false, true), bEmissions)
            assertEquals(listOf(false), cEmissions)

            // Election 3: "b" remains active on another visibility update; no key emits
            coordinator.reportVisibility("b", 0.9f, 60f)
            testScheduler.advanceTimeBy(150)

            assertEquals(listOf(false, true, false), aEmissions)
            assertEquals(listOf(false, true), bEmissions)
            assertEquals(listOf(false), cEmissions)

            // Election 4: "c" becomes active, "b" becomes inactive; "a" remains inactive with no emission
            coordinator.reportGone("b")
            coordinator.reportVisibility("c", 1.0f, 10f)
            testScheduler.advanceTimeBy(150)

            assertEquals(listOf(false, true, false), aEmissions)
            assertEquals(listOf(false, true, false), bEmissions)
            assertEquals(listOf(false, true), cEmissions)

            coordinator.release()
        }

    @Test
    fun captionsPreference_persistsAcrossCoordinatorInstances() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val first = FeedPlaybackCoordinator(context, settings, dispatcher)
            assertFalse(first.captionsEnabled.value)

            first.setCaptionsEnabled(true)
            testScheduler.advanceUntilIdle()
            assertTrue(first.captionsEnabled.value)
            assertTrue(settings.captionsEnabled)
            first.release()

            val reloadedSettings = SettingsRepository(context)
            val second = FeedPlaybackCoordinator(context, reloadedSettings, dispatcher)
            assertTrue(second.captionsEnabled.value)
            second.release()
        }

    @Test
    fun acquiredPlayer_appliesTextTrackOverridesOnTracksChangedAndDetachesListenerOnRelease() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val listeners = mutableListOf<Player.Listener>()
            var currentParams = TrackSelectionParameters.DEFAULT
            var currentTracks = Tracks.EMPTY

            val fakePlayer =
                mockk<ExoPlayer>(relaxed = true) {
                    every { addListener(any()) } answers { listeners.add(firstArg()) }
                    every { removeListener(any()) } answers { listeners.remove(firstArg()) }
                    every { trackSelectionParameters } answers { currentParams }
                    every { trackSelectionParameters = any() } answers { currentParams = firstArg() }
                    every { getCurrentTracks() } answers { currentTracks }
                }

            val coordinator =
                FeedPlaybackCoordinator(
                    context = context,
                    settings = settings,
                    mainDispatcher = dispatcher,
                    playerFactory = { fakePlayer },
                )

            coordinator.setCaptionsEnabled(true)
            testScheduler.advanceUntilIdle()

            coordinator.acquirePlayer("post/1", "https://example.com/1/playlist.m3u8")
            assertEquals(1, listeners.size)

            val captionedTracks =
                Tracks(
                    listOf(
                        trackGroup(MimeTypes.VIDEO_H264, supported = true),
                        trackGroup(MimeTypes.TEXT_VTT, supported = true),
                    ),
                )
            currentTracks = captionedTracks
            listeners.single().onTracksChanged(captionedTracks)

            assertFalse(C.TRACK_TYPE_TEXT in currentParams.disabledTrackTypes)
            assertTrue(currentParams.overrides.values.any { it.type == C.TRACK_TYPE_TEXT })

            // Non-captioned stream clears text overrides without disabling the user's preference.
            val videoOnlyTracks = Tracks(listOf(trackGroup(MimeTypes.VIDEO_H264, supported = true)))
            currentTracks = videoOnlyTracks
            listeners.single().onTracksChanged(videoOnlyTracks)

            assertTrue(C.TRACK_TYPE_TEXT in currentParams.disabledTrackTypes)
            assertTrue(currentParams.overrides.values.none { it.type == C.TRACK_TYPE_TEXT })
            assertTrue(coordinator.captionsEnabled.value)

            // Disabling captions clears overrides and disables text tracks even when captions exist.
            currentTracks = captionedTracks
            listeners.single().onTracksChanged(captionedTracks)
            assertFalse(C.TRACK_TYPE_TEXT in currentParams.disabledTrackTypes)

            coordinator.setCaptionsEnabled(false)
            testScheduler.advanceUntilIdle()
            assertTrue(C.TRACK_TYPE_TEXT in currentParams.disabledTrackTypes)
            assertTrue(currentParams.overrides.values.none { it.type == C.TRACK_TYPE_TEXT })

            val registeredListener = listeners.single()
            coordinator.release()
            verify { fakePlayer.removeListener(registeredListener) }
            verify { fakePlayer.release() }
            assertTrue(listeners.isEmpty())
        }

    private fun trackGroup(
        mime: String,
        supported: Boolean,
    ): Tracks.Group =
        Tracks.Group(
            TrackGroup(Format.Builder().setSampleMimeType(mime).build()),
            false,
            intArrayOf(if (supported) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE),
            booleanArrayOf(false),
        )
}
