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
import kotlinx.coroutines.delay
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
    private val trackFactory: (sampleRate: Int) -> AudioTrack = ::defaultStreamAudioTrack,
) {
    private val _state = MutableStateFlow(VoicePreviewPlaybackState())
    val state: StateFlow<VoicePreviewPlaybackState> = _state.asStateFlow()

    private val lock = Any()
    private var playbackGeneration: Long = 0L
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
        val sameClip =
            synchronized(lock) {
                loadedFilePath == clip.pcmFile.absolutePath && cachedSamples != null
            }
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
        val shouldResume =
            synchronized(lock) {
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
                playbackGeneration += 1L
                playbackJob?.cancel()
                playbackJob = null
                currentSampleOffset = seekSampleOffset(clamped, samples.size)
                audioTrack?.pauseAndFlushSafe()
                _state.value =
                    _state.value.copy(
                        progress = clamped,
                        positionMs = positionMsForProgress(cachedDurationMs, clamped),
                        durationMs = cachedDurationMs,
                    )
                wasPlaying
            }
        if (shouldResume) {
            startStreamingPlayback()
        }
    }

    fun pause() {
        synchronized(lock) {
            playbackGeneration += 1L
            playbackJob?.cancel()
            playbackJob = null
            audioTrack?.pauseAndFlushSafe()
            _state.value = _state.value.copy(isPlaying = false)
        }
    }

    fun stop() {
        synchronized(lock) {
            playbackGeneration += 1L
            playbackJob?.cancel()
            playbackJob = null
            audioTrack?.releaseSafe()
            audioTrack = null
            cachedSamples = null
            loadedFilePath = null
            cachedSampleRate = VOICE_SAMPLE_RATE_HZ
            cachedDurationMs = 0L
            currentSampleOffset = 0
            pendingSeekProgress = null
            _state.value = VoicePreviewPlaybackState()
        }
    }

    fun release() {
        stop()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun loadAndPlay(clip: RecordedVoiceClip) {
        val initialSeek = synchronized(lock) { pendingSeekProgress }
        stop()
        val loadGen = synchronized(lock) { ++playbackGeneration }
        val job =
            scope.launch {
                try {
                    val samples = withContext(ioDispatcher) { readPcmSamples(clip.pcmFile) }
                    if (samples.isEmpty()) {
                        synchronized(lock) {
                            if (playbackGeneration == loadGen) _state.value = VoicePreviewPlaybackState()
                        }
                        return@launch
                    }
                    val actualDurationMs =
                        clip.durationMs.takeIf { it > 0L }
                            ?: (samples.size * MILLIS_PER_SECOND / clip.sampleRate.coerceAtLeast(1))
                    val track = trackFactory(clip.sampleRate)
                    val context = currentCoroutineContext()
                    val installed =
                        synchronized(lock) {
                            val active = context.isActive && playbackGeneration == loadGen
                            if (active) {
                                audioTrack?.releaseSafe()
                                loadedFilePath = clip.pcmFile.absolutePath
                                cachedSamples = samples
                                cachedSampleRate = clip.sampleRate
                                cachedDurationMs = actualDurationMs
                                currentSampleOffset = initialSeek?.let { seekSampleOffset(it, samples.size) } ?: 0
                                audioTrack = track
                            }
                            active
                        }
                    if (installed) startStreamingPlayback(expectedGeneration = loadGen) else track.releaseSafe()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    Timber.e(e, "Failed to load local voice preview")
                    if (synchronized(lock) { playbackGeneration == loadGen }) stop()
                }
            }
        synchronized(lock) {
            if (playbackGeneration == loadGen) playbackJob = job else job.cancel()
        }
    }

    private fun startStreamingPlayback(expectedGeneration: Long? = null) {
        val setup =
            synchronized(lock) {
                val samples = cachedSamples
                if (samples == null || (expectedGeneration != null && playbackGeneration != expectedGeneration)) {
                    null
                } else {
                    if (currentSampleOffset >= samples.size) currentSampleOffset = 0
                    playbackGeneration += 1L
                    playbackJob?.cancel()
                    playbackJob = null
                    StreamingSetup(
                        generation = playbackGeneration,
                        samples = samples,
                        startOffset = currentSampleOffset,
                        sampleRate = cachedSampleRate,
                        durationMs = cachedDurationMs,
                        existingTrack = audioTrack,
                    )
                }
            } ?: return

        val track =
            setup.existingTrack
                ?: runCatching { trackFactory(setup.sampleRate) }.getOrElse { err ->
                    Timber.e(err, "Failed to prepare AudioTrack for voice preview")
                    synchronized(lock) {
                        if (playbackGeneration == setup.generation) _state.value = _state.value.copy(isPlaying = false)
                    }
                    return
                }

        synchronized(lock) {
            if (playbackGeneration != setup.generation) {
                if (setup.existingTrack == null) track.releaseSafe()
            } else {
                if (setup.existingTrack == null) {
                    audioTrack?.releaseSafe()
                    audioTrack = track
                }
                val initialProgress =
                    (setup.startOffset.toFloat() / setup.samples.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                _state.value =
                    VoicePreviewPlaybackState(
                        isPlaying = true,
                        progress = initialProgress,
                        positionMs = positionMsForProgress(setup.durationMs, initialProgress),
                        durationMs = setup.durationMs,
                    )
                val request =
                    StreamRequest(
                        setup.generation,
                        track,
                        setup.samples,
                        setup.startOffset,
                        setup.sampleRate,
                        setup.durationMs,
                    )
                playbackJob = scope.launch(ioDispatcher) { streamSamples(request) }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun streamSamples(request: StreamRequest) {
        if (synchronized(lock) { playbackGeneration != request.generation }) return
        val chunkSamples = (request.sampleRate / CHUNKS_PER_SECOND).coerceAtLeast(MIN_CHUNK_SAMPLES)
        try {
            val startHeadFrames = request.track.playbackHeadFrames()
            val playResult = runCatching { request.track.play() }
            if (playResult.isFailure) {
                Timber.e(playResult.exceptionOrNull(), "AudioTrack failed to start voice preview")
                handleStreamFailure(request.generation, request.track)
            } else {
                when (val outcome = writeSampleChunks(request, chunkSamples)) {
                    WriteOutcome.Cancelled -> Unit
                    WriteOutcome.Failed -> handleStreamFailure(request.generation, request.track)
                    is WriteOutcome.Completed ->
                        finishNormalPlayback(
                            request = request,
                            startHeadFrames = startHeadFrames,
                            totalWrittenFrames = outcome.writtenFrames,
                        )
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Timber.e(e, "Error streaming voice preview")
            handleStreamFailure(request.generation, request.track)
        }
    }

    private suspend fun writeSampleChunks(
        request: StreamRequest,
        chunkSamples: Int,
    ): WriteOutcome {
        val context = currentCoroutineContext()
        var localOffset = request.startOffset
        var totalWrittenFrames = 0L
        var terminalOutcome: WriteOutcome? = null
        while (terminalOutcome == null && context.isActive && localOffset < request.samples.size) {
            if (synchronized(lock) { playbackGeneration != request.generation }) {
                terminalOutcome = WriteOutcome.Cancelled
            } else {
                val toWrite = (request.samples.size - localOffset).coerceAtMost(chunkSamples)
                val written = request.track.write(request.samples, localOffset, toWrite, AudioTrack.WRITE_BLOCKING)
                terminalOutcome =
                    synchronized(lock) {
                        if (!context.isActive || playbackGeneration != request.generation) {
                            WriteOutcome.Cancelled
                        } else if (written <= 0) {
                            Timber.w("AudioTrack write failed during voice preview (result=%d)", written)
                            WriteOutcome.Failed
                        } else {
                            localOffset += written
                            totalWrittenFrames += written
                            currentSampleOffset = localOffset
                            val progress =
                                (localOffset.toFloat() / request.samples.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                            _state.value =
                                VoicePreviewPlaybackState(
                                    isPlaying = true,
                                    progress = progress,
                                    positionMs = positionMsForProgress(request.durationMs, progress),
                                    durationMs = request.durationMs,
                                )
                            null
                        }
                    }
            }
        }
        return terminalOutcome
            ?: if (context.isActive && synchronized(lock) { playbackGeneration == request.generation }) {
                WriteOutcome.Completed(totalWrittenFrames)
            } else {
                WriteOutcome.Cancelled
            }
    }

    private suspend fun finishNormalPlayback(
        request: StreamRequest,
        startHeadFrames: Long,
        totalWrittenFrames: Long,
    ) {
        val context = currentCoroutineContext()
        val playedBeforeStop = request.track.playedFramesSince(startHeadFrames)
        val shouldDrain =
            synchronized(lock) {
                if (context.isActive && playbackGeneration == request.generation) {
                    request.track.stopSafe()
                    true
                } else {
                    false
                }
            }
        if (!shouldDrain) return

        drainBufferedFrames(
            track = request.track,
            startHeadFrames = startHeadFrames,
            totalWrittenFrames = totalWrittenFrames,
            playedBeforeStop = playedBeforeStop,
            sampleRate = request.sampleRate,
            isStillCurrent = { synchronized(lock) { playbackGeneration == request.generation } },
        )

        synchronized(lock) {
            if (context.isActive && playbackGeneration == request.generation) {
                currentSampleOffset = 0
                _state.value =
                    VoicePreviewPlaybackState(
                        isPlaying = false,
                        progress = 0f,
                        positionMs = 0L,
                        durationMs = request.durationMs,
                    )
            }
        }
    }

    private fun handleStreamFailure(
        generation: Long,
        track: AudioTrack,
    ) {
        synchronized(lock) {
            if (playbackGeneration == generation) {
                track.pauseAndFlushSafe()
                _state.value = _state.value.copy(isPlaying = false)
            }
        }
    }

    private class StreamingSetup(
        val generation: Long,
        val samples: ShortArray,
        val startOffset: Int,
        val sampleRate: Int,
        val durationMs: Long,
        val existingTrack: AudioTrack?,
    )

    private class StreamRequest(
        val generation: Long,
        val track: AudioTrack,
        val samples: ShortArray,
        val startOffset: Int,
        val sampleRate: Int,
        val durationMs: Long,
    )

    private sealed interface WriteOutcome {
        data class Completed(
            val writtenFrames: Long,
        ) : WriteOutcome

        data object Failed : WriteOutcome

        data object Cancelled : WriteOutcome
    }

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L
        private const val CHUNKS_PER_SECOND = 20
        private const val MIN_CHUNK_SAMPLES = 256
    }
}

private const val STREAM_BUFFER_MULTIPLIER = 2
private const val MIN_STREAM_BUFFER_BYTES = 4_096
private const val UINT32_MASK = 0xFFFF_FFFFL
private const val DRAIN_MILLIS_PER_SECOND = 1_000L
private const val DRAIN_POLL_INTERVAL_MS = 16L
private const val DRAIN_MARGIN_MS = 100L
private const val MAX_DRAIN_WAIT_MS = 5_000L

private fun readPcmSamples(file: java.io.File): ShortArray {
    return if (!file.exists()) ShortArray(0) else pcmBytesToShortArray(file.readBytes())
}

private suspend fun drainBufferedFrames(
    track: AudioTrack,
    startHeadFrames: Long,
    totalWrittenFrames: Long,
    playedBeforeStop: Long,
    sampleRate: Int,
    isStillCurrent: () -> Boolean,
) {
    if (totalWrittenFrames <= 0L || playedBeforeStop >= totalWrittenFrames) return
    val remainingFrames = (totalWrittenFrames - playedBeforeStop).coerceAtLeast(0L)
    val remainingMs = (remainingFrames * DRAIN_MILLIS_PER_SECOND) / sampleRate.coerceAtLeast(1)
    val maxWaitMs = remainingMs.coerceAtMost(MAX_DRAIN_WAIT_MS) + DRAIN_MARGIN_MS
    var waitedMs = 0L
    while (currentCoroutineContext().isActive && isStillCurrent() && waitedMs < maxWaitMs) {
        if (track.playedFramesSince(startHeadFrames) >= totalWrittenFrames) {
            break
        }
        val stepMs = DRAIN_POLL_INTERVAL_MS.coerceAtMost(maxWaitMs - waitedMs)
        delay(stepMs)
        waitedMs += stepMs
    }
}

private fun AudioTrack.stopSafe() {
    runCatching { stop() }
}

private fun AudioTrack.releaseSafe() {
    pauseAndFlushSafe()
    runCatching { release() }
}

private fun AudioTrack.pauseAndFlushSafe() {
    runCatching {
        pause()
        flush()
    }
}

private fun AudioTrack.playbackHeadFrames(): Long {
    return runCatching { playbackHeadPosition.toLong() and UINT32_MASK }.getOrDefault(0L)
}

private fun AudioTrack.playedFramesSince(startHeadFrames: Long): Long {
    val currentHead = playbackHeadFrames()
    return if (currentHead >= startHeadFrames) {
        currentHead - startHeadFrames
    } else {
        0L
    }
}

private fun defaultStreamAudioTrack(sampleRate: Int): AudioTrack {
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
    if (track.state != AudioTrack.STATE_INITIALIZED) {
        runCatching { track.release() }
        error("AudioTrack failed to initialize for sampleRate=$sampleRate")
    }
    return track
}
