package blue.catbird.feature.video

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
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
