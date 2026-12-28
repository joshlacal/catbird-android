package blue.catbird.feature.chat.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MlsSdkManager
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

data class VoicePlaybackState(
    val activeMessageId: String? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Float = 0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessageId: String? = null,
)

/**
 * Fetches, decrypts, Opus-decodes (via `MlsSdkManager.decodeOpusVoiceToPcm`), and plays
 * encrypted voice messages using Android [AudioTrack]. Only one voice message plays at a time.
 */
class VoiceMessagePlayer(
    private val sdkManager: MlsSdkManager,
    private val attachmentCache: MLSImageCache,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val trackFactory: (Int) -> AudioTrack = { bufferBytes ->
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
                    .setSampleRate(VOICE_SAMPLE_RATE_HZ)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            ).setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
    },
) {
    private val _state = MutableStateFlow(VoicePlaybackState())
    val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()

    private val lock = Any()
    private var audioTrack: AudioTrack? = null
    private var cachedMessageId: String? = null
    private var cachedSamples: ShortArray? = null
    private var cachedDurationMs: Long = 0L
    private var currentSampleOffset: Int = 0
    private var pendingSeekProgress: Float? = null
    private var progressJob: Job? = null
    private var loadJob: Job? = null

    fun togglePlayPause(
        messageId: String,
        embed: MLSAudioEmbedData,
    ) {
        val current = _state.value
        if (current.activeMessageId == messageId) {
            when {
                current.isLoading -> Unit
                current.isPlaying -> pause()
                cachedMessageId == messageId && cachedSamples != null -> startPlayback(messageId)
                else -> loadAndPlay(messageId, embed)
            }
            return
        }
        loadAndPlay(messageId, embed)
    }

    fun seekTo(
        messageId: String,
        progress: Float,
        embed: MLSAudioEmbedData? = null,
    ) {
        val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val current = _state.value
        val samples = cachedSamples
        when {
            current.activeMessageId == messageId && cachedMessageId == messageId && samples != null -> {
                val newOffset = seekSampleOffset(clamped, samples.size)
                synchronized(lock) {
                    currentSampleOffset = newOffset
                    audioTrack?.let { track ->
                        runCatching {
                            track.pause()
                            track.setPlaybackHeadPosition(newOffset)
                            if (current.isPlaying) {
                                track.play()
                            }
                        }
                    }
                }
                _state.value =
                    current.copy(
                        progress = clamped,
                        positionMs = positionMsForProgress(cachedDurationMs, clamped),
                    )
            }
            current.activeMessageId == messageId && current.isLoading -> {
                pendingSeekProgress = clamped
                _state.value =
                    current.copy(
                        progress = clamped,
                        positionMs = positionMsForProgress(current.durationMs, clamped),
                    )
            }
            embed != null -> {
                loadAndPlay(messageId, embed, initialProgress = clamped)
            }
        }
    }

    fun pause() {
        progressJob?.cancel()
        progressJob = null
        synchronized(lock) {
            audioTrack?.let { track ->
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        currentSampleOffset = track.playbackHeadPosition.coerceIn(0, cachedSamples?.size ?: 0)
                        track.pause()
                    }
                }
            }
        }
        _state.value = _state.value.copy(isPlaying = false)
    }

    fun stop() {
        loadJob?.cancel()
        loadJob = null
        progressJob?.cancel()
        progressJob = null
        releaseTrack()
        currentSampleOffset = 0
        pendingSeekProgress = null
        _state.value = VoicePlaybackState()
    }

    fun release() {
        stop()
        cachedSamples = null
        cachedMessageId = null
        cachedDurationMs = 0L
    }

    // Transport, decryption and Opus decode failures all surface a retryable bubble error.
    @Suppress("TooGenericExceptionCaught")
    private fun loadAndPlay(
        messageId: String,
        embed: MLSAudioEmbedData,
        initialProgress: Float = 0f,
    ) {
        val clampedInitial = if (initialProgress.isFinite()) initialProgress.coerceIn(0f, 1f) else 0f
        stop()
        pendingSeekProgress = clampedInitial
        _state.value =
            VoicePlaybackState(
                activeMessageId = messageId,
                isLoading = true,
                progress = clampedInitial,
                positionMs = positionMsForProgress(embed.durationMs, clampedInitial),
                durationMs = embed.durationMs,
            )
        loadJob =
            scope.launch {
                try {
                    val samples =
                        withContext(ioDispatcher) {
                            val keyBytes = MLSBlobCrypto.base64Decode(embed.key)
                            val ivBytes = MLSBlobCrypto.base64Decode(embed.iv)
                            val opusBytes = attachmentCache.getImageBytes(embed.blobId, keyBytes, ivBytes, embed.sha256)
                            val pcmBytes = sdkManager.decodeOpusVoiceToPcm(opusBytes)
                            pcmBytesToShortArray(pcmBytes)
                        }
                    if (samples.isEmpty()) {
                        _state.value = VoicePlaybackState(errorMessageId = messageId)
                        return@launch
                    }
                    val actualDurationMs =
                        embed.durationMs.takeIf { it > 0L }
                            ?: (samples.size * MILLIS_PER_SECOND / VOICE_SAMPLE_RATE_HZ)
                    val targetProgress = pendingSeekProgress ?: clampedInitial
                    pendingSeekProgress = null
                    cachedMessageId = messageId
                    cachedSamples = samples
                    cachedDurationMs = actualDurationMs
                    currentSampleOffset = seekSampleOffset(targetProgress, samples.size)
                    prepareStaticTrack(samples)
                    startPlayback(messageId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    Timber.e(e, "Failed to load or decode voice message $messageId")
                    _state.value = VoicePlaybackState(errorMessageId = messageId)
                }
            }
    }

    private fun prepareStaticTrack(samples: ShortArray) {
        releaseTrack()
        val track = trackFactory(samples.size * 2)
        track.write(samples, 0, samples.size)
        synchronized(lock) {
            audioTrack = track
        }
    }

    private fun startPlayback(messageId: String) {
        val samples = cachedSamples ?: return
        val durationMs = cachedDurationMs
        if (currentSampleOffset >= samples.size) {
            currentSampleOffset = 0
        }
        val started =
            synchronized(lock) {
                val track = audioTrack
                if (track == null) {
                    false
                } else {
                    runCatching {
                        track.setPlaybackHeadPosition(currentSampleOffset)
                        track.play()
                    }.onFailure { err ->
                        Timber.e(err, "AudioTrack failed to play voice message $messageId")
                        _state.value = VoicePlaybackState(errorMessageId = messageId)
                    }.isSuccess
                }
            }
        if (started) {
            val initialProgress = currentSampleOffset.toFloat() / samples.size.coerceAtLeast(1)
            _state.value =
                VoicePlaybackState(
                    activeMessageId = messageId,
                    isPlaying = true,
                    isLoading = false,
                    progress = initialProgress,
                    positionMs = positionMsForProgress(durationMs, initialProgress),
                    durationMs = durationMs,
                )
            progressJob?.cancel()
            progressJob = scope.launch { pollPlaybackProgress(messageId, samples.size, durationMs) }
        }
    }

    private suspend fun pollPlaybackProgress(
        messageId: String,
        totalSamples: Int,
        durationMs: Long,
    ) {
        var keepPolling = true
        while (currentCoroutineContext().isActive && keepPolling) {
            val head = synchronized(lock) { audioTrack?.playbackHeadPosition ?: totalSamples }
            if (head >= totalSamples) {
                resetTrackToStart()
                _state.value =
                    VoicePlaybackState(
                        activeMessageId = messageId,
                        isPlaying = false,
                        progress = 0f,
                        positionMs = 0L,
                        durationMs = durationMs,
                    )
                keepPolling = false
            } else {
                val progress = (head.toFloat() / totalSamples.coerceAtLeast(1)).coerceIn(0f, 1f)
                _state.value =
                    VoicePlaybackState(
                        activeMessageId = messageId,
                        isPlaying = true,
                        isLoading = false,
                        progress = progress,
                        positionMs = positionMsForProgress(durationMs, progress),
                        durationMs = durationMs,
                    )
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }
    }

    private fun resetTrackToStart() {
        currentSampleOffset = 0
        synchronized(lock) {
            audioTrack?.let { track ->
                runCatching {
                    track.pause()
                    track.setPlaybackHeadPosition(0)
                }
            }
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
        private const val PROGRESS_POLL_INTERVAL_MS = 50L
    }
}
