package blue.catbird.feature.video

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import java.util.Locale

/**
 * Screen-wide player preferences for the vertical video feed. They live above the pager so
 * muting or turning captions on carries over to every page the user swipes to.
 */
data class VideoFeedControlsState(
    val muted: Boolean = false,
    val captionsEnabled: Boolean = false,
) {
    fun toggleMute(): VideoFeedControlsState = copy(muted = !muted)

    fun toggleCaptions(): VideoFeedControlsState = copy(captionsEnabled = !captionsEnabled)

    /** Captions only render when the user wants them and this stream actually carries them. */
    fun showsCaptions(captionsAvailable: Boolean): Boolean = captionsEnabled && captionsAvailable
}

object VideoFeedSeek {
    /** Position for a scrub-bar fraction, clamped to the stream; unknown duration seeks to 0. */
    fun positionForFraction(
        fraction: Float,
        durationMs: Long,
    ): Long {
        if (durationMs <= 0L || fraction.isNaN()) return 0L
        return (fraction.coerceIn(0f, 1f) * durationMs).toLong().coerceIn(0L, durationMs)
    }

    /** Scrub-bar fraction for a playback position; 0 while the duration is unknown. */
    fun fractionForPosition(
        positionMs: Long,
        durationMs: Long,
    ): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    fun formatTime(ms: Long): String {
        val totalSeconds = ms.coerceAtLeast(0L) / 1000
        return String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
    }
}

object VideoFeedCaptions {
    /** True when the stream exposes at least one playable text (caption/subtitle) track. */
    fun available(tracks: Tracks): Boolean = firstTextGroup(tracks) != null

    /** Override that selects the first playable caption track, or null when there is none. */
    fun override(tracks: Tracks): TrackSelectionOverride? =
        firstTextGroup(tracks)?.let { group ->
            val index = (0 until group.length).firstOrNull { group.isTrackSupported(it) } ?: return null
            TrackSelectionOverride(group.mediaTrackGroup, index)
        }

    private fun firstTextGroup(tracks: Tracks): Tracks.Group? =
        tracks.groups.firstOrNull { group ->
            group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { group.isTrackSupported(it) }
        }
}
