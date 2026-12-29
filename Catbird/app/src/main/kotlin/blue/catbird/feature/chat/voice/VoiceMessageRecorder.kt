package blue.catbird.feature.chat.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
import timber.log.Timber
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class RecordedVoiceClip(
    val pcmFile: File,
    val sampleRate: Int,
    val durationMs: Long,
)

/**
 * Captures 16-bit LE mono PCM audio using Android [AudioRecord] directly to a temporary
 * cache file suitable for `MlsSdkManager.prepareVoiceMessage`. Retains clip ownership across
 * pre-send review and transient send failures, deleting the temp file only on [markSendComplete],
 * [discard]/[cancel], new recording start, or capture failure.
 */
@Suppress("TooManyFunctions")
class VoiceMessageRecorder(
    context: Context,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val cacheDir = File(context.applicationContext.cacheDir, RECORDINGS_DIR_NAME)
    private val stateMachine = VoiceRecorderStateMachine()
    private val _state = MutableStateFlow<VoiceRecordingState>(VoiceRecordingState.Idle)
    val state: StateFlow<VoiceRecordingState> = _state.asStateFlow()

    private val isRecordingFlag = AtomicBoolean(false)
    private var recordingJob: Job? = null
    private var activeTempFile: File? = null
    private var retainedClip: RecordedVoiceClip? = null
    private var activeSampleRate: Int = VOICE_SAMPLE_RATE_HZ
    private var startedAtMs: Long = 0L

    /** Returns the currently retained clip during `Reviewing`, `Processing`, or `SendFailed`. */
    fun retainedClip(): RecordedVoiceClip? = retainedClip

    /**
     * Begins capturing microphone audio. Caller must hold `Manifest.permission.RECORD_AUDIO`.
     * Cleans up any previously retained clip before starting a new capture.
     * Returns `true` if capture started successfully.
     */
    @SuppressLint("MissingPermission")
    fun start(locked: Boolean = true): Boolean {
        if (isRecordingFlag.get()) return true
        clearRetainedClip()
        val created = createAudioRecord()
        return if (created == null) {
            _state.value = stateMachine.onError(VoiceRecorderErrorReason.RECORDER_UNAVAILABLE)
            false
        } else {
            launchCapture(created.first, created.second, created.third, locked)
            true
        }
    }

    /**
     * Stops active recording and transitions to [VoiceRecordingState.Reviewing] without uploading,
     * retaining ownership of the temporary PCM file for local preview and later send or discard.
     */
    suspend fun stopForReview(): RecordedVoiceClip? {
        if (!isRecordingFlag.compareAndSet(true, false)) {
            return null
        }
        val job = recordingJob
        recordingJob = null
        job?.join()

        val file = activeTempFile
        activeTempFile = null
        val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceIn(0L, MAX_VOICE_DURATION_MS)
        val hasAudio = file != null && file.exists() && file.length() > 0L
        val canReview = hasAudio && stateMachine.stopForReview(isMaxDurationReached = false, durationMs = elapsedMs)
        return if (canReview && file != null) {
            val clip =
                RecordedVoiceClip(
                    pcmFile = file,
                    sampleRate = activeSampleRate,
                    durationMs = elapsedMs,
                )
            retainedClip = clip
            _state.value = stateMachine.state
            clip
        } else {
            file?.let(::cleanupTempVoiceFile)
            if (stateMachine.state is VoiceRecordingState.Recording) {
                stateMachine.onError(VoiceRecorderErrorReason.RECORDING_TOO_SHORT)
            }
            _state.value = stateMachine.state
            null
        }
    }

    /**
     * Stops active recording and immediately transitions to [VoiceRecordingState.Processing].
     * The recorder retains ownership of [RecordedVoiceClip.pcmFile] until [markSendComplete]
     * or [discard]/[cancel] is called so failed sends can be retried inline.
     */
    suspend fun stopForSend(): RecordedVoiceClip? {
        if (!isRecordingFlag.compareAndSet(true, false)) {
            return null
        }
        val job = recordingJob
        recordingJob = null
        job?.join()

        val file = activeTempFile
        activeTempFile = null
        val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceIn(0L, MAX_VOICE_DURATION_MS)
        val hasAudio = file != null && file.exists() && file.length() > 0L
        val canSend = hasAudio && stateMachine.requestSend(durationMs = elapsedMs)
        return if (canSend && file != null) {
            val clip =
                RecordedVoiceClip(
                    pcmFile = file,
                    sampleRate = activeSampleRate,
                    durationMs = elapsedMs,
                )
            retainedClip = clip
            _state.value = stateMachine.state
            clip
        } else {
            file?.let(::cleanupTempVoiceFile)
            if (stateMachine.state is VoiceRecordingState.Recording) {
                stateMachine.onError(VoiceRecorderErrorReason.RECORDING_TOO_SHORT)
            }
            _state.value = stateMachine.state
            null
        }
    }

    /**
     * Transitions from [VoiceRecordingState.Reviewing] to [VoiceRecordingState.Processing]
     * and returns the retained clip for upload.
     */
    fun beginSendFromReview(): RecordedVoiceClip? = transitionRetainedClipToProcessing(stateMachine::sendFromReview)

    /**
     * Transitions from [VoiceRecordingState.SendFailed] to [VoiceRecordingState.Processing]
     * and returns the retained clip for retry.
     */
    fun beginRetrySend(): RecordedVoiceClip? = transitionRetainedClipToProcessing(stateMachine::retrySend)

    private fun transitionRetainedClipToProcessing(transition: () -> Boolean): RecordedVoiceClip? {
        val clip = retainedClip
        val result =
            when {
                clip == null -> null
                !clip.pcmFile.exists() || clip.pcmFile.length() <= 0L -> {
                    discard()
                    null
                }
                !transition() -> null
                else -> {
                    _state.value = stateMachine.state
                    clip
                }
            }
        return result
    }

    fun discard() {
        isRecordingFlag.set(false)
        recordingJob?.cancel()
        recordingJob = null
        activeTempFile?.let(::cleanupTempVoiceFile)
        activeTempFile = null
        clearRetainedClip()
        _state.value = stateMachine.discard()
    }

    fun cancel() {
        discard()
    }

    fun markSendComplete() {
        clearRetainedClip()
        _state.value = stateMachine.onSendComplete()
    }

    fun markSendFailed(errorMessage: String) {
        _state.value = stateMachine.onSendFailed(errorMessage)
    }

    fun clearError() {
        if (_state.value is VoiceRecordingState.Error) {
            _state.value = stateMachine.reset()
        }
    }

    internal fun adoptClipForReviewForTest(
        clip: RecordedVoiceClip,
        waveformSamples: List<Float> = listOf(0.4f, 0.7f),
        isMaxDurationReached: Boolean = false,
    ) {
        clearRetainedClip()
        stateMachine.startRecording(locked = true)
        waveformSamples.forEachIndexed { index, sample ->
            stateMachine.appendSample(sample, ((index + 1) * 100L).coerceAtMost(clip.durationMs))
        }
        if (stateMachine.stopForReview(isMaxDurationReached = isMaxDurationReached, durationMs = clip.durationMs)) {
            retainedClip = clip
        }
        _state.value = stateMachine.state
    }

    private fun clearRetainedClip() {
        retainedClip?.pcmFile?.let(::cleanupTempVoiceFile)
        retainedClip = null
    }

    private fun launchCapture(
        audioRecord: AudioRecord,
        sampleRate: Int,
        minBufferBytes: Int,
        locked: Boolean,
    ) {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val outputFile = File(cacheDir, "voice_${UUID.randomUUID()}.pcm")
        activeTempFile = outputFile
        activeSampleRate = sampleRate
        startedAtMs = System.currentTimeMillis()
        isRecordingFlag.set(true)
        _state.value = stateMachine.startRecording(locked = locked)

        recordingJob =
            scope.launch(ioDispatcher) {
                runCaptureSession(audioRecord, outputFile, sampleRate, minBufferBytes)
            }
    }

    // Device AudioRecord / IO failures clean up temp PCM and surface a recoverable error.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runCaptureSession(
        audioRecord: AudioRecord,
        outputFile: File,
        sampleRate: Int,
        minBufferBytes: Int,
    ) {
        var failureReason: VoiceRecorderErrorReason? = null
        var reachedMaxDuration = false
        try {
            captureLoop(audioRecord, outputFile, sampleRate, minBufferBytes) {
                reachedMaxDuration = true
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: SecurityException) {
            Timber.w(e, "Voice recording permission revoked mid-capture")
            failureReason = VoiceRecorderErrorReason.PERMISSION_DENIED
        } catch (e: Exception) {
            Timber.e(e, "Voice recording failed")
            failureReason = VoiceRecorderErrorReason.RECORDER_UNAVAILABLE
        } finally {
            releaseAudioRecord(audioRecord)
        }

        if (failureReason != null) {
            cleanupTempVoiceFile(outputFile)
            activeTempFile = null
            isRecordingFlag.set(false)
            _state.value = stateMachine.onError(failureReason)
        } else if (reachedMaxDuration && isRecordingFlag.compareAndSet(true, false)) {
            val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceIn(0L, MAX_VOICE_DURATION_MS)
            activeTempFile = null
            val hasAudio = outputFile.exists() && outputFile.length() > 0L
            if (hasAudio && stateMachine.stopForReview(isMaxDurationReached = true, durationMs = elapsedMs)) {
                retainedClip = RecordedVoiceClip(outputFile, sampleRate, elapsedMs)
                _state.value = stateMachine.state
            } else {
                cleanupTempVoiceFile(outputFile)
                if (stateMachine.state is VoiceRecordingState.Recording) {
                    stateMachine.onError(VoiceRecorderErrorReason.RECORDING_TOO_SHORT)
                }
                _state.value = stateMachine.state
            }
        }
    }

    private suspend fun captureLoop(
        audioRecord: AudioRecord,
        outputFile: File,
        sampleRate: Int,
        minBufferBytes: Int,
        onMaxReached: () -> Unit,
    ) {
        val chunkSamples = (sampleRate / SAMPLES_PER_METER_TICK).coerceAtLeast(minBufferBytes / 2)
        val buffer = ShortArray(chunkSamples)
        val byteBuffer = ByteArray(chunkSamples * 2)
        var lastMeterMs = 0L
        var keepReading = true

        audioRecord.startRecording()
        BufferedOutputStream(FileOutputStream(outputFile)).use { output ->
            while (currentCoroutineContext().isActive && isRecordingFlag.get() && keepReading) {
                val read = audioRecord.read(buffer, 0, buffer.size)
                when {
                    read > 0 -> {
                        writeLittleEndianPcm(buffer, read, byteBuffer, output)
                        lastMeterMs =
                            maybeRecordMeterSample(buffer, read, lastMeterMs) {
                                onMaxReached()
                                keepReading = false
                            }
                    }
                    read < 0 -> {
                        Timber.w("AudioRecord.read returned error code $read")
                        keepReading = false
                    }
                }
            }
            output.flush()
        }
    }

    private fun maybeRecordMeterSample(
        buffer: ShortArray,
        read: Int,
        lastMeterMs: Long,
        onMaxReached: () -> Unit,
    ): Long {
        val elapsedMs = System.currentTimeMillis() - startedAtMs
        val shouldSample = elapsedMs - lastMeterMs >= METER_INTERVAL_MS || elapsedMs >= MAX_VOICE_DURATION_MS
        if (!shouldSample) return lastMeterMs
        val maxReached = stateMachine.appendSample(computePcmRmsLevel(buffer, read), elapsedMs)
        _state.value = stateMachine.state
        if (maxReached) {
            onMaxReached()
        }
        return elapsedMs
    }

    companion object {
        private const val RECORDINGS_DIR_NAME = "voice_recordings"
        private const val METER_INTERVAL_MS = 60L
        private const val SAMPLES_PER_METER_TICK = 20
    }
}

private const val BUFFER_MULTIPLIER = 2
private const val BYTE_MASK = 0xFF
private const val BITS_PER_BYTE = 8
private val CANDIDATE_SAMPLE_RATES = intArrayOf(48_000, 44_100, 16_000)

private fun writeLittleEndianPcm(
    samples: ShortArray,
    count: Int,
    byteBuffer: ByteArray,
    output: BufferedOutputStream,
) {
    var outIndex = 0
    for (i in 0 until count) {
        val s = samples[i].toInt()
        byteBuffer[outIndex++] = (s and BYTE_MASK).toByte()
        byteBuffer[outIndex++] = ((s shr BITS_PER_BYTE) and BYTE_MASK).toByte()
    }
    output.write(byteBuffer, 0, outIndex)
}

@SuppressLint("MissingPermission")
private fun createAudioRecord(): Triple<AudioRecord, Int, Int>? {
    for (sampleRate in CANDIDATE_SAMPLE_RATES) {
        val minBuffer =
            AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        if (minBuffer <= 0) continue
        val record =
            runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * BUFFER_MULTIPLIER,
                )
            }.getOrNull()
        if (record != null && record.state == AudioRecord.STATE_INITIALIZED) {
            return Triple(record, sampleRate, minBuffer)
        }
        record?.release()
    }
    return null
}

private fun releaseAudioRecord(audioRecord: AudioRecord) {
    runCatching {
        if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            audioRecord.stop()
        }
    }
    runCatching { audioRecord.release() }
}

private fun cleanupTempVoiceFile(file: File) {
    runCatching {
        if (file.exists()) {
            file.delete()
        }
    }
}
