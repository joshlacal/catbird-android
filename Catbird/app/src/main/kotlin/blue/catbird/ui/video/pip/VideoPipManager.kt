package blue.catbird.ui.video.pip

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.annotation.DrawableRes
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * CompositionLocal providing access to the [VideoPipManager] singleton.
 */
val LocalVideoPipManager = staticCompositionLocalOf<VideoPipManager?> { null }

/**
 * Central coordinator for Android Picture-in-Picture (PiP) lifecycle and controls.
 *
 * Coordinates active video playback with the system PiP window, ensures valid
 * aspect ratio clamping ([0.4184, 2.3900]), binds remote action intents (Play/Pause,
 * Rewind 10s, Forward 10s), and drives source bounds transition animations.
 */
@Singleton
class VideoPipManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        companion object {
            const val ACTION_PIP_PLAY_PAUSE = "blue.catbird.pip.ACTION_PLAY_PAUSE"
            const val ACTION_PIP_REWIND = "blue.catbird.pip.ACTION_REWIND"
            const val ACTION_PIP_FORWARD = "blue.catbird.pip.ACTION_FORWARD"

            private const val REQUEST_CODE_PLAY_PAUSE = 101
            private const val REQUEST_CODE_REWIND = 102
            private const val REQUEST_CODE_FORWARD = 103

            const val MIN_ASPECT_RATIO = 1f / 2.39f // ~0.4184
            const val MAX_ASPECT_RATIO = 2.39f // 2.3900
        }

        private var activePlayerRef: WeakReference<ExoPlayer>? = null
        val activePlayer: ExoPlayer? get() = activePlayerRef?.get()

        private val _state = MutableStateFlow(PipPlaybackState())

        /** Hand-off state; [PipPlaybackState.showsPipSurface] drives the PiP surface in MainActivity. */
        val state: StateFlow<PipPlaybackState> = _state.asStateFlow()

        private var pendingActivity: Activity? = null

        private val _isInPipMode = MutableStateFlow(false)
        val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

        private val _isPlaying = MutableStateFlow(false)
        val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

        var currentAspectRatio: Rational = Rational(16, 9)
            private set

        var currentSourceRect: Rect? = null
            private set

        private var playerListener: Player.Listener? = null

        val isPipSupported: Boolean
            get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

        fun registerPlayer(
            player: ExoPlayer,
            width: Int = 16,
            height: Int = 9,
            sourceRect: Rect? = null,
        ) {
            if (activePlayer !== player) {
                detachListener()
                activePlayerRef = WeakReference(player)
                val listener =
                    object : Player.Listener {
                        override fun onIsPlayingChanged(playing: Boolean) {
                            dispatch(PipEvent.PlayingChanged(playing))
                        }
                    }
                player.addListener(listener)
                playerListener = listener
            }
            currentAspectRatio = clampAspectRatio(width, height)
            currentSourceRect = sourceRect
            dispatch(PipEvent.Register(ownerOf(player), player.isPlaying))
        }

        /**
         * The registering UI left composition but does not own the player's lifetime (the
         * fullscreen dialog borrows the feed coordinator's player). While PiP is pending or
         * showing, the player stays registered so the PiP window and its remote actions work.
         */
        fun detachOwner(player: ExoPlayer) {
            dispatch(PipEvent.Unregister(ownerOf(player)))
        }

        /** The registering UI is about to release the player: drop it now, closing PiP if needed. */
        fun unregisterPlayer() {
            val owner = _state.value.owner
            if (owner == null) {
                clearRegistration()
            } else {
                dispatch(PipEvent.Unregister(owner, ownerReleasesPlayer = true))
            }
        }

        /**
         * Enters PiP from an explicit user action. Returns false when the system refuses, so the
         * caller dismisses its own UI only after a real hand-off.
         */
        fun requestPipHandoff(activity: Activity): Boolean {
            dispatch(PipEvent.RequestPip)
            val entered = enterPip(activity)
            if (!entered) dispatch(PipEvent.PipEnterFailed)
            return entered
        }

        /** The signed-in shell was rebuilt for another account (or signed out). */
        fun onAccountShellDisposed(activity: Activity?) {
            pendingActivity = activity
            try {
                dispatch(PipEvent.ShellDisposed)
            } finally {
                pendingActivity = null
            }
        }

        fun onActivityResumed() {
            dispatch(PipEvent.ActivityResumed)
        }

        private fun ownerOf(player: ExoPlayer): String = "player@" + System.identityHashCode(player)

        private fun dispatch(event: PipEvent) {
            val transition = PipPlaybackReducer.reduce(_state.value, event)
            _state.value = transition.state
            _isInPipMode.value = transition.state.inPip
            _isPlaying.value = transition.state.owner != null && transition.state.isPlaying
            val player = activePlayer
            transition.effects.forEach { effect ->
                when (effect) {
                    PipEffect.PLAY -> player?.play()
                    PipEffect.PAUSE -> player?.pause()
                    PipEffect.CLEAR_REGISTRATION -> clearRegistration()
                    PipEffect.EXIT_PIP -> exitPip(pendingActivity)
                }
            }
        }

        private fun detachListener() {
            val player = activePlayer
            val listener = playerListener
            if (player != null && listener != null) player.removeListener(listener)
            playerListener = null
        }

        private fun clearRegistration() {
            detachListener()
            activePlayerRef = null
            _isPlaying.value = false
        }

        private fun exitPip(activity: Activity?) {
            if (activity == null) return
            // There is no "leave PiP" API; moving the task back closes the PiP window.
            if (activity.isInPictureInPictureMode) activity.moveTaskToBack(false)
        }

        fun updateSourceRect(rect: Rect) {
            currentSourceRect = rect
        }

        fun updateAspectRatio(
            width: Int,
            height: Int,
        ) {
            currentAspectRatio = clampAspectRatio(width, height)
        }

        fun onPipModeChanged(isInPip: Boolean) {
            dispatch(PipEvent.PipModeChanged(isInPip))
        }

        fun onActivityStopped() {
            dispatch(PipEvent.ActivityStopped)
        }

        fun togglePlayPause() {
            if (activePlayer == null) return
            dispatch(PipEvent.TogglePlayPause)
        }

        fun seekBy(offsetMs: Long) {
            val player = activePlayer ?: return
            val current = player.currentPosition
            val duration = player.duration
            val maxDuration = if (duration > 0L) duration else Long.MAX_VALUE
            val newPos = (current + offsetMs).coerceIn(0L, maxDuration)
            player.seekTo(newPos)
        }

        fun enterPip(activity: Activity): Boolean {
            if (!isPipSupported || activePlayer == null) return false
            return try {
                val params = buildPipParams(activity, isPlaying = _isPlaying.value)
                activity.enterPictureInPictureMode(params)
            } catch (e: Exception) {
                Timber.e(e, "Failed to enter Picture-in-Picture mode")
                false
            }
        }

        fun buildPipParams(
            activity: Activity,
            isPlaying: Boolean = _isPlaying.value,
        ): PictureInPictureParams {
            val builder =
                PictureInPictureParams
                    .Builder()
                    .setAspectRatio(currentAspectRatio)

            currentSourceRect?.let { rect ->
                if (!rect.isEmpty) {
                    builder.setSourceRectHint(rect)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(activePlayer != null && isPlaying)
                builder.setSeamlessResizeEnabled(true)
            }

            val actions =
                listOf(
                    createRemoteAction(
                        context = activity,
                        iconRes = android.R.drawable.ic_media_rew,
                        title = "Rewind 10s",
                        action = ACTION_PIP_REWIND,
                        requestCode = REQUEST_CODE_REWIND,
                    ),
                    createRemoteAction(
                        context = activity,
                        iconRes = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                        title = if (isPlaying) "Pause" else "Play",
                        action = ACTION_PIP_PLAY_PAUSE,
                        requestCode = REQUEST_CODE_PLAY_PAUSE,
                    ),
                    createRemoteAction(
                        context = activity,
                        iconRes = android.R.drawable.ic_media_ff,
                        title = "Forward 10s",
                        action = ACTION_PIP_FORWARD,
                        requestCode = REQUEST_CODE_FORWARD,
                    ),
                )
            builder.setActions(actions)

            return builder.build()
        }

        private fun createRemoteAction(
            context: Context,
            @DrawableRes iconRes: Int,
            title: String,
            action: String,
            requestCode: Int,
        ): RemoteAction {
            val intent = Intent(action).setPackage(context.packageName)
            val pendingIntent =
                PendingIntent.getBroadcast(
                    context,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val icon = Icon.createWithResource(context, iconRes)
            return RemoteAction(icon, title, title, pendingIntent)
        }

        fun clampAspectRatio(
            width: Int,
            height: Int,
        ): Rational {
            if (width <= 0 || height <= 0) return Rational(16, 9)
            val ratio = width.toFloat() / height.toFloat()
            return when {
                ratio < MIN_ASPECT_RATIO -> Rational(1000, 2390)
                ratio > MAX_ASPECT_RATIO -> Rational(2390, 1000)
                else -> Rational(width, height)
            }
        }
    }
