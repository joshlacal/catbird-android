package blue.catbird.feature.chat.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

data class VoicePreviewPlaybackState(
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

/**
 * Lightweight local PCM playback controller using Android [AudioTrack] (`MODE_STREAM`)
 * for previewing a retained [RecordedVoiceClip] in `Reviewing` or `SendFailed` states.
 */
class VoicePreviewPlayer(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(VoicePreviewPlaybackState())
    val state: StateFlow<VoicePreviewPlaybackState> = _state.asStateFlow()

    private val lock = Any()
    private var audioTrack: AudioTrack? = null
    private var loadedFilePath: String? = null
    private var cachedSamples: ShortArray? = null
    private var cachedSampleRate: Int = VOICE_SAMPLE_RATE_HZ
    private var cachedDurationMs: Long = 0L
    private var currentSampleOffset: Int = 0
    private var pendingSeekProgress: Float? = null
    private var playbackJob: Job? = null

    fun togglePlayPause(clip: RecordedVoiceClip) {
        val current = _state.value
        val sameClip = loadedFilePath == clip.pcmFile.absolutePath && cachedSamples != null
        when {
            current.isPlaying && sameClip -> pause()
            sameClip -> startStreamingPlayback()
            else -> loadAndPlay(clip)
        }
    }

    fun seekTo(
        clip: RecordedVoiceClip,
        progress: Float,
    ) {
        val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val durationMs = clip.durationMs.coerceAtLeast(0L)
        val sameClip = loadedFilePath == clip.pcmFile.absolutePath
        val samples = if (sameClip) cachedSamples else null

        if (samples == null) {
            pendingSeekProgress = clamped
            _state.value =
                VoicePreviewPlaybackState(
                    isPlaying = false,
                    progress = clamped,
                    positionMs = positionMsForProgress(durationMs, clamped),
                    durationMs = durationMs,
                )
            return
        }

        val wasPlaying = _state.value.isPlaying
        playbackJob?.cancel()
        playbackJob = null
        synchronized(lock) {
            currentSampleOffset = seekSampleOffset(clamped, samples.size)
            audioTrack?.let { track ->
                runCatching {
                    track.pause()
                    track.flush()
                }
            }
        }
        _state.value =
            _state.value.copy(
                progress = clamped,
                positionMs = positionMsForProgress(cachedDurationMs, clamped),
                durationMs = cachedDurationMs,
            )
        if (wasPlaying) {
            startStreamingPlayback()
        }
    }

    fun pause() {
        playbackJob?.cancel()
        playbackJob = null
        synchronized(lock) {
            audioTrack?.let { track ->
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                        track.flush()
                    }
                }
            }
        }
        _state.value = _state.value.copy(isPlaying = false)
    }

    fun stop() {
        playbackJob?.cancel()
        playbackJob = null
        releaseTrack()
        currentSampleOffset = 0
        pendingSeekProgress = null
        _state.value = VoicePreviewPlaybackState()
    }

    fun release() {
        stop()
        cachedSamples = null
        loadedFilePath = null
        cachedDurationMs = 0L
    }

    @Suppress("TooGenericExceptionCaught")
    private fun loadAndPlay(clip: RecordedVoiceClip) {
        val initialSeek = pendingSeekProgress
        stop()
        playbackJob =
            scope.launch {
                try {
                    val samples =
                        withContext(ioDispatcher) {
                            if (!clip.pcmFile.exists()) {
                                ShortArray(0)
                            } else {
                                pcmBytesToShortArray(clip.pcmFile.readBytes())
                            }
                        }
                    if (samples.isEmpty()) {
                        _state.value = VoicePreviewPlaybackState()
                        return@launch
                    }
                    val actualDurationMs =
                        clip.durationMs.takeIf { it > 0L }
                            ?: (samples.size * MILLIS_PER_SECOND / clip.sampleRate.coerceAtLeast(1))
                    loadedFilePath = clip.pcmFile.absolutePath
                    cachedSamples = samples
                    cachedSampleRate = clip.sampleRate
                    cachedDurationMs = actualDurationMs
                    currentSampleOffset =
                        if (initialSeek != null) {
                            seekSampleOffset(initialSeek, samples.size)
                        } else {
                            0
                        }
                    prepareStreamTrack(clip.sampleRate)
                    startStreamingPlayback()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    Timber.e(e, "Failed to load local voice preview")
                    stop()
                }
            }
    }

    private fun prepareStreamTrack(sampleRate: Int) {
        releaseTrack()
        val minBuffer =
            AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        val bufferBytes = (minBuffer * STREAM_BUFFER_MULTIPLIER).coerceAtLeast(MIN_STREAM_BUFFER_BYTES)
        val track =
            AudioTrack
                .Builder()
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                ).setAudioFormat(
                    AudioFormat
                        .Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                ).setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        synchronized(lock) {
            audioTrack = track
        }
    }

    private fun startStreamingPlayback() {
        val samples = cachedSamples ?: return
        val durationMs = cachedDurationMs
        val sampleRate = cachedSampleRate
        if (currentSampleOffset >= samples.size) {
            currentSampleOffset = 0
        }
        val initialProgress = (currentSampleOffset.toFloat() / samples.size.coerceAtLeast(1)).coerceIn(0f, 1f)
        _state.value =
            VoicePreviewPlaybackState(
                isPlaying = true,
                progress = initialProgress,
                positionMs = positionMsForProgress(durationMs, initialProgress),
                durationMs = durationMs,
            )
        playbackJob?.cancel()
        playbackJob =
            scope.launch(ioDispatcher) {
                streamSamples(samples, sampleRate, durationMs)
            }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun streamSamples(
        samples: ShortArray,
        sampleRate: Int,
        durationMs: Long,
    ) {
        val chunkSamples = (sampleRate / CHUNKS_PER_SECOND).coerceAtLeast(MIN_CHUNK_SAMPLES)
        val track = synchronized(lock) { audioTrack } ?: return
        try {
            runCatching { track.play() }.onFailure { err ->
                Timber.e(err, "AudioTrack failed to start voice preview")
                _state.value = _state.value.copy(isPlaying = false)
                return
            }

            while (currentCoroutineContext().isActive && currentSampleOffset < samples.size) {
                val remaining = samples.size - currentSampleOffset
                val toWrite = remaining.coerceAtMost(chunkSamples)
                val written = track.write(samples, currentSampleOffset, toWrite, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) {
                    break
                }
                currentSampleOffset += written
                val progress = (currentSampleOffset.toFloat() / samples.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                _state.value =
                    VoicePreviewPlaybackState(
                        isPlaying = true,
                        progress = progress,
                        positionMs = positionMsForProgress(durationMs, progress),
                        durationMs = durationMs,
                    )
            }

            if (currentCoroutineContext().isActive && currentSampleOffset >= samples.size) {
                currentSampleOffset = 0
                synchronized(lock) {
                    runCatching {
                        track.pause()
                        track.flush()
                    }
                }
                _state.value =
                    VoicePreviewPlaybackState(
                        isPlaying = false,
                        progress = 0f,
                        positionMs = 0L,
                        durationMs = durationMs,
                    )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Timber.e(e, "Error streaming voice preview")
            _state.value = _state.value.copy(isPlaying = false)
        }
    }

    private fun releaseTrack() {
        synchronized(lock) {
            audioTrack?.let { track ->
                runCatching {
                    track.pause()
                    track.flush()
                }
                runCatching { track.release() }
            }
            audioTrack = null
        }
    }

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L
        private const val CHUNKS_PER_SECOND = 20
        private const val MIN_CHUNK_SAMPLES = 256
        private const val STREAM_BUFFER_MULTIPLIER = 2
        private const val MIN_STREAM_BUFFER_BYTES = 4_096
    }
}
