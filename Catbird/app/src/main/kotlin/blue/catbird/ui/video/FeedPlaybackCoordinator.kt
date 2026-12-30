package blue.catbird.ui.video

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@Suppress("TooManyFunctions")
class FeedPlaybackCoordinator
    internal constructor(
        private val context: Context,
        private val settings: SettingsRepository,
        private val mainDispatcher: CoroutineDispatcher,
        private val playerFactory: () -> ExoPlayer,
    ) {
        @Inject
        constructor(
            @ApplicationContext context: Context,
            settings: SettingsRepository,
            @MainDispatcher mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
        ) : this(
            context = context,
            settings = settings,
            mainDispatcher = mainDispatcher,
            playerFactory = { ExoPlayer.Builder(context).build() },
        )

        private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)

        private val _activeKey = MutableStateFlow<String?>(null)
        val activeKey: StateFlow<String?> = _activeKey.asStateFlow()

        fun isActiveFlow(key: String): Flow<Boolean> = _activeKey.map { it == key }.distinctUntilChanged()

        val autoplayEnabled: StateFlow<Boolean> =
            settings
                .observeAutoplayDisabled()
                .map { !it }
                .stateIn(scope, SharingStarted.Eagerly, !settings.autoplayDisabled)

        val captionsEnabled: StateFlow<Boolean> =
            settings
                .observeCaptionsEnabled()
                .stateIn(scope, SharingStarted.Eagerly, settings.captionsEnabled)

        private val _muted = MutableStateFlow(true)
        val muted: StateFlow<Boolean> = _muted.asStateFlow()

        private data class Candidate(
            val fraction: Float,
            val centerDistance: Float,
            val postDate: Instant?,
        )

        private val candidateReports = mutableMapOf<String, Candidate>()
        private var manualKey: String? = null
        private var electionJob: Job? = null

        private var exoPlayer: ExoPlayer? = null
        private var currentPlayerKey: String? = null
        private var playerCaptionsListener: Player.Listener? = null

        init {
            scope.launch { autoplayEnabled.collect { scheduleElection() } }
            scope.launch {
                muted.collect { isMuted ->
                    exoPlayer?.let { player ->
                        player.volume = if (isMuted) 0f else 1f
                    }
                }
            }
            scope.launch {
                captionsEnabled.collect { enabled ->
                    exoPlayer?.let { player ->
                        VideoCaptions.applyTo(player, enabled)
                    }
                }
            }
        }

        fun setMuted(muted: Boolean) {
            _muted.value = muted
        }

        fun setCaptionsEnabled(enabled: Boolean) {
            if (settings.captionsEnabled != enabled) {
                settings.captionsEnabled = enabled
            }
            exoPlayer?.let { player ->
                VideoCaptions.applyTo(player, enabled)
            }
        }

        fun reportVisibility(
            key: String,
            visibleFraction: Float,
            centerDistancePx: Float,
            postDate: Instant? = null,
        ) {
            candidateReports[key] = Candidate(visibleFraction, centerDistancePx, postDate)
            if (key == manualKey && visibleFraction <= 0f) manualKey = null
            scheduleElection()
        }

        fun reportGone(key: String) {
            candidateReports.remove(key)
            if (manualKey == key) manualKey = null
            if (_activeKey.value == key) {
                _activeKey.value = null
                exoPlayer?.pause()
            }
            scheduleElection()
        }

        fun requestActivation(key: String) {
            manualKey = key
            _activeKey.value = key
        }

        private fun scheduleElection() {
            if (electionJob?.isActive == true) return
            electionJob =
                scope.launch {
                    delay(100)
                    recomputeActiveKey()
                }
        }

        private fun recomputeActiveKey() {
            val manual = manualKey?.takeIf { (candidateReports[it]?.fraction ?: 0f) > 0f }
            val winner =
                manual ?: if (autoplayEnabled.value) {
                    candidateReports.entries
                        .asSequence()
                        .filter { it.value.fraction >= 0.5f }
                        .minWithOrNull(
                            compareByDescending<Map.Entry<String, Candidate>> { it.value.postDate }
                                .thenByDescending { it.key == _activeKey.value }
                                .thenBy { it.value.centerDistance }
                                .thenBy { it.key },
                        )?.key
                } else {
                    null
                }
            if (winner == null && _activeKey.value != null) exoPlayer?.pause()
            _activeKey.value = winner
        }

        private var mediaSessionHelper: MediaSessionHelper? = null

        fun acquirePlayer(
            key: String,
            mediaUri: String,
            mimeType: String? = null,
        ): ExoPlayer {
            val player =
                exoPlayer ?: playerFactory().apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = if (_muted.value) 0f else 1f
                    val captionsListener =
                        object : Player.Listener {
                            override fun onTracksChanged(tracks: Tracks) {
                                VideoCaptions.applyTo(this@apply, captionsEnabled.value, tracks)
                            }
                        }
                    addListener(captionsListener)
                    playerCaptionsListener = captionsListener
                    VideoCaptions.applyTo(this, captionsEnabled.value, currentTracks)
                    exoPlayer = this
                }
            if (currentPlayerKey != key) {
                currentPlayerKey = key
                VideoCaptions.applyTo(player, captionsEnabled.value, Tracks.EMPTY)
                player.setMediaItem(
                    MediaItem
                        .Builder()
                        .setUri(mediaUri)
                        .setMimeType(mimeType)
                        .build(),
                )
                player.prepare()
            } else if (player.playbackState == Player.STATE_IDLE) {
                player.prepare()
            }
            player.volume = if (_muted.value) 0f else 1f
            if (mediaSessionHelper == null) {
                mediaSessionHelper = MediaSessionHelper(context, player)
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
            manualKey = null
            _activeKey.value = null
            playerCaptionsListener?.let { listener ->
                exoPlayer?.removeListener(listener)
            }
            playerCaptionsListener = null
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
