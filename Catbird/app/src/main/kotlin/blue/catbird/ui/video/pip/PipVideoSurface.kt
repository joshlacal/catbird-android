package blue.catbird.ui.video.pip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Full-bleed video drawn over the app UI while the PiP window shows a player whose own
 * screen (the fullscreen dialog) is gone. The app UI stays composed underneath so the
 * feed's playback coordinator, and the player it owns, survive the hand-off.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PipVideoSurface(manager: VideoPipManager) {
    val state by manager.state.collectAsStateWithLifecycle()
    val player = manager.activePlayer
    if (!state.showsPipSurface || player == null) return

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setBackgroundColor(android.graphics.Color.BLACK)
                this.player = player
            }
        },
        update = { view -> if (view.player !== player) view.player = player },
        onRelease = { view -> view.player = null },
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .semantics { contentDescription = "Picture-in-picture video" },
    )
}
