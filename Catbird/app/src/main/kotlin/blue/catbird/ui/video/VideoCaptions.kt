package blue.catbird.ui.video

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks

/**
 * Shared closed-caption track detection and selection helper for Media3 [Player] instances.
 */
object VideoCaptions {
    /** True when the stream exposes at least one playable text (caption/subtitle) track. */
    fun available(tracks: Tracks): Boolean = firstTextGroup(tracks) != null

    /** Override that selects the first playable caption track, or null when there is none. */
    fun override(tracks: Tracks): TrackSelectionOverride? =
        firstTextGroup(tracks)?.let { group ->
            val index = (0 until group.length).firstOrNull { group.isTrackSupported(it) } ?: return null
            TrackSelectionOverride(group.mediaTrackGroup, index)
        }

    /**
     * Applies closed-caption track selection parameters to [player].
     *
     * When [enabled] is true and [player] already has an active text override targeting one of the
     * current [tracks] groups (for example, a specific language selected via Media3's fullscreen
     * subtitle picker), that explicit selection is preserved.
     */
    fun applyTo(
        player: Player,
        enabled: Boolean,
        tracks: Tracks = player.currentTracks,
    ) {
        val currentParams = player.trackSelectionParameters
        if (enabled && available(tracks) && hasActiveTextOverrideForTracks(currentParams, tracks)) {
            return
        }

        val override = if (enabled) override(tracks) else null
        val builder =
            currentParams
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, override == null)
        override?.let { builder.setOverrideForType(it) }
        val updated = builder.build()
        if (updated != currentParams) {
            player.trackSelectionParameters = updated
        }
    }

    private fun hasActiveTextOverrideForTracks(
        params: TrackSelectionParameters,
        tracks: Tracks,
    ): Boolean {
        if (C.TRACK_TYPE_TEXT in params.disabledTrackTypes) return false
        val textGroups =
            tracks.groups
                .asSequence()
                .filter { it.type == C.TRACK_TYPE_TEXT }
                .map { it.mediaTrackGroup }
                .toSet()
        return params.overrides.values.any { override ->
            override.type == C.TRACK_TYPE_TEXT && override.mediaTrackGroup in textGroups
        }
    }

    private fun firstTextGroup(tracks: Tracks): Tracks.Group? =
        tracks.groups.firstOrNull { group ->
            group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { group.isTrackSupported(it) }
        }
}
