package blue.catbird.feature.video

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import blue.catbird.ui.video.VideoCaptions
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFeedControlsTest {
    @Test
    fun seek_clampsToStream() {
        assertEquals(0L, VideoFeedSeek.positionForFraction(-0.5f, 60_000L))
        assertEquals(60_000L, VideoFeedSeek.positionForFraction(1.7f, 60_000L))
        assertEquals(30_000L, VideoFeedSeek.positionForFraction(0.5f, 60_000L))
    }

    @Test
    fun seek_unknownDurationOrNaN_goesToStart() {
        assertEquals(0L, VideoFeedSeek.positionForFraction(0.5f, C.TIME_UNSET.coerceAtLeast(0L)))
        assertEquals(0L, VideoFeedSeek.positionForFraction(0.5f, -1L))
        assertEquals(0L, VideoFeedSeek.positionForFraction(Float.NaN, 60_000L))
    }

    @Test
    fun fraction_clampedAndZeroWithoutDuration() {
        assertEquals(1f, VideoFeedSeek.fractionForPosition(90_000L, 60_000L))
        assertEquals(0f, VideoFeedSeek.fractionForPosition(10_000L, 0L))
        assertEquals(0.25f, VideoFeedSeek.fractionForPosition(15_000L, 60_000L))
    }

    @Test
    fun formatTime_minutesAndSeconds() {
        assertEquals("0:00", VideoFeedSeek.formatTime(-5L))
        assertEquals("1:05", VideoFeedSeek.formatTime(65_400L))
    }

    @Test
    fun muteAndCaptions_persistAcrossPages() {
        // The state lives above the pager: a page change hands the same value to the next page.
        val muted = VideoFeedControlsState().toggleMute().toggleCaptions()
        val nextPage = muted.copy()
        assertTrue(nextPage.muted)
        assertTrue(nextPage.captionsEnabled)
        assertFalse(nextPage.toggleMute().muted)
    }

    @Test
    fun captions_onlyShownWhenStreamHasThem() {
        val wanted = VideoFeedControlsState(captionsEnabled = true)
        assertFalse(wanted.showsCaptions(captionsAvailable = false))
        assertTrue(wanted.showsCaptions(captionsAvailable = true))
        assertFalse(VideoFeedControlsState().showsCaptions(captionsAvailable = true))
    }

    @Test
    fun captionAvailability_followsTextTracks() {
        assertFalse(VideoFeedCaptions.available(Tracks.EMPTY))
        assertNull(VideoFeedCaptions.override(Tracks.EMPTY))

        val videoOnly = tracksOf(group(MimeTypes.VIDEO_H264, supported = true))
        assertFalse(VideoFeedCaptions.available(videoOnly))

        val unsupportedText = tracksOf(group(MimeTypes.TEXT_VTT, supported = false))
        assertFalse(VideoFeedCaptions.available(unsupportedText))

        val withVtt = tracksOf(group(MimeTypes.VIDEO_H264, supported = true), group(MimeTypes.TEXT_VTT, supported = true))
        assertTrue(VideoFeedCaptions.available(withVtt))
        val override = VideoFeedCaptions.override(withVtt)
        assertNotNull(override)
        assertEquals(C.TRACK_TYPE_TEXT, override!!.type)
    }

    @Test
    fun videoCaptionsApplyTo_enablesDisablesAndPreservesExplicitTrackChoice() {
        var params = TrackSelectionParameters.DEFAULT
        val player =
            mockk<Player>(relaxed = true) {
                every { trackSelectionParameters } answers { params }
                every { trackSelectionParameters = any() } answers { params = firstArg() }
            }

        val englishFormat =
            Format
                .Builder()
                .setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("en")
                .build()
        val englishGroup =
            Tracks.Group(
                TrackGroup("en", englishFormat),
                false,
                intArrayOf(C.FORMAT_HANDLED),
                booleanArrayOf(false),
            )
        val spanishFormat =
            Format
                .Builder()
                .setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("es")
                .build()
        val spanishGroup =
            Tracks.Group(
                TrackGroup("es", spanishFormat),
                false,
                intArrayOf(C.FORMAT_HANDLED),
                booleanArrayOf(false),
            )
        val multiTrack = tracksOf(group(MimeTypes.VIDEO_H264, supported = true), englishGroup, spanishGroup)

        // Enabling captions selects the first supported text track.
        VideoCaptions.applyTo(player, enabled = true, tracks = multiTrack)
        assertFalse(C.TRACK_TYPE_TEXT in params.disabledTrackTypes)
        val initialOverride = params.overrides.values.single()
        assertEquals(englishGroup.mediaTrackGroup, initialOverride.mediaTrackGroup)

        // If user explicitly picked Spanish in Media3's fullscreen picker, re-applying preserves it.
        val spanishOverride = TrackSelectionOverride(spanishGroup.mediaTrackGroup, 0)
        params =
            params
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(spanishOverride)
                .build()
        VideoCaptions.applyTo(player, enabled = true, tracks = multiTrack)
        val preservedOverride = params.overrides.values.single()
        assertEquals(spanishGroup.mediaTrackGroup, preservedOverride.mediaTrackGroup)

        // Disabling captions clears overrides and disables text tracks.
        VideoCaptions.applyTo(player, enabled = false, tracks = multiTrack)
        assertTrue(C.TRACK_TYPE_TEXT in params.disabledTrackTypes)
        assertTrue(params.overrides.values.none { it.type == C.TRACK_TYPE_TEXT })
    }

    private fun group(
        mime: String,
        supported: Boolean,
    ): Tracks.Group =
        Tracks.Group(
            TrackGroup(Format.Builder().setSampleMimeType(mime).build()),
            false,
            intArrayOf(if (supported) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE),
            booleanArrayOf(false),
        )

    private fun tracksOf(vararg groups: Tracks.Group) = Tracks(groups.toList())
}
