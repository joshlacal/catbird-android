package blue.catbird.ui.video

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.MainDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FeedPlaybackCoordinator
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val settings: SettingsRepository,
        @MainDispatcher private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)

        private val _activeKey = MutableStateFlow<String?>(null)
        val activeKey: StateFlow<String?> = _activeKey.asStateFlow()

        val autoplayEnabled: StateFlow<Boolean> =
            settings
                .observeAutoplayDisabled()
                .map { !it }
                .stateIn(scope, SharingStarted.Eagerly, !settings.autoplayDisabled)

        private val _muted = MutableStateFlow(true)
        val muted: StateFlow<Boolean> = _muted.asStateFlow()

        private val candidateReports = mutableMapOf<String, Pair<Float, Float>>()
        private var electionJob: Job? = null

        private var exoPlayer: ExoPlayer? = null
        private var currentPlayerKey: String? = null

        init {
            scope.launch {
                muted.collect { isMuted ->
                    exoPlayer?.let { player ->
                        player.volume = if (isMuted) 0f else 1f
                    }
                }
            }
        }

        fun setMuted(muted: Boolean) {
            _muted.value = muted
        }

        fun reportVisibility(
            key: String,
            visibleFraction: Float,
            centerDistancePx: Float,
        ) {
            candidateReports[key] = visibleFraction to centerDistancePx
            scheduleElection()
        }

        fun reportGone(key: String) {
            candidateReports.remove(key)
            if (_activeKey.value == key) {
                _activeKey.value = null
                exoPlayer?.pause()
            }
            scheduleElection()
        }

        fun requestActivation(key: String) {
            _activeKey.value = key
        }

        private fun scheduleElection() {
            if (!autoplayEnabled.value) return
            electionJob?.cancel()
            electionJob =
                scope.launch {
                    delay(100)
                    recomputeActiveKey()
                }
        }

        private fun recomputeActiveKey() {
            if (!autoplayEnabled.value) return
            val eligible = candidateReports.filter { it.value.first >= 0.5f }
            if (eligible.isEmpty()) {
                _activeKey.value = null
                exoPlayer?.pause()
                return
            }
            val winner = eligible.minByOrNull { it.value.second }?.key
            if (winner != null && winner != _activeKey.value) {
                _activeKey.value = winner
            }
        }

        private var mediaSessionHelper: MediaSessionHelper? = null

        fun acquirePlayer(
            key: String,
            mediaUri: String,
        ): ExoPlayer {
            val player =
                exoPlayer ?: ExoPlayer.Builder(context).build().apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = if (_muted.value) 0f else 1f
                    exoPlayer = this
                }
            if (currentPlayerKey != key) {
                currentPlayerKey = key
                player.setMediaItem(MediaItem.fromUri(mediaUri))
                player.prepare()
                if (mediaSessionHelper == null) {
                    mediaSessionHelper = MediaSessionHelper(context, player)
                }
                mediaSessionHelper?.attachSession(title = "Video Playback", artist = "Catbird Feed")
            }
            return player
        }

        fun releasePlayer(key: String) {
            if (currentPlayerKey == key) {
                exoPlayer?.pause()
                mediaSessionHelper?.releaseSession()
                mediaSessionHelper = null
            }
        }

        fun pauseAll() {
            exoPlayer?.pause()
            mediaSessionHelper?.releaseSession()
            mediaSessionHelper = null
        }

        /** Frees the shared player. Called when the owning NavHost leaves composition (account switch). */
        fun release() {
            pauseAll()
            electionJob?.cancel()
            candidateReports.clear()
            _activeKey.value = null
            exoPlayer?.release()
            exoPlayer = null
            currentPlayerKey = null
            scope.cancel()
        }
    }

val LocalFeedPlaybackCoordinator =
    staticCompositionLocalOf<FeedPlaybackCoordinator> {
        error("FeedPlaybackCoordinator not provided")
    }
