package blue.catbird.ui.video

import android.content.Context
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import timber.log.Timber

/**
 * Helper to manage Media3 MediaSession integration for active video playback.
 */
class MediaSessionHelper(
    private val context: Context,
    private val player: Player,
) {
    private var mediaSession: MediaSession? = null

    fun attachSession(title: String = "Catbird Video", artist: String = "Catbird Feed") {
        try {
            if (mediaSession == null) {
                mediaSession = MediaSession.Builder(context, player)
                    .setId("CatbirdMediaSession_${System.currentTimeMillis()}")
                    .build()
            }
            val metadata = MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .build()
            player.playlistMetadata = metadata
        } catch (e: Exception) {
            Timber.w(e, "Failed to attach MediaSession")
        }
    }

    fun releaseSession() {
        try {
            mediaSession?.release()
            mediaSession = null
        } catch (e: Exception) {
            Timber.w(e, "Failed to release MediaSession")
        }
    }
}
