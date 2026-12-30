package blue.catbird.feature.chat.voice

/**
 * Immutable state for the voice message recorder UI.
 */
sealed interface VoiceRecordingState {
    data object Idle : VoiceRecordingState

    data class Recording(
        val elapsedMs: Long = 0L,
        val waveformSamples: List<Float> = emptyList(),
        val isLocked: Boolean = false,
    ) : VoiceRecordingState

    data class Reviewing(
        val durationMs: Long,
        val waveformSamples: List<Float> = emptyList(),
        val isMaxDurationReached: Boolean = false,
    ) : VoiceRecordingState

    data object Processing : VoiceRecordingState

    data class SendFailed(
        val durationMs: Long,
        val waveformSamples: List<Float> = emptyList(),
        val errorMessage: String,
    ) : VoiceRecordingState

    data class Error(
        val reason: VoiceRecorderErrorReason,
    ) : VoiceRecordingState
}

enum class VoiceRecorderErrorReason {
    PERMISSION_DENIED,
    RECORDING_TOO_SHORT,
    RECORDER_UNAVAILABLE,
    SEND_FAILED,
    ACCOUNT_CHANGED,
}

sealed interface VoiceSendOutcome {
    data object Sent : VoiceSendOutcome

    data class Failed(
        val errorMessage: String,
    ) : VoiceSendOutcome

    data object Blocked : VoiceSendOutcome

    data object Discarded : VoiceSendOutcome
}

class StaleVoiceClipOwnerException : IllegalStateException("Active account or conversation changed")

val VoiceRecordingState.showsRecorderBar: Boolean
    get() =
        when (this) {
            is VoiceRecordingState.Recording,
            is VoiceRecordingState.Reviewing,
            VoiceRecordingState.Processing,
            is VoiceRecordingState.SendFailed,
            -> true
            VoiceRecordingState.Idle,
            is VoiceRecordingState.Error,
            -> false
        }

/**
 * Pure state machine governing voice message recording lifecycle, live waveform history,
 * pre-send review, lock/cancel semantics, minimum duration validation, max-duration capping,
 * and inline send-failure recovery.
 */
@Suppress("TooManyFunctions")
class VoiceRecorderStateMachine(
    private val minDurationMs: Long = MIN_VOICE_DURATION_MS,
    private val maxDurationMs: Long = MAX_VOICE_DURATION_MS,
    private val maxWaveformPoints: Int = 48,
) {
    var state: VoiceRecordingState = VoiceRecordingState.Idle
        private set

    private var lastClipDurationMs: Long = 0L
    private var lastClipWaveformSamples: List<Float> = emptyList()

    fun startRecording(locked: Boolean = false): VoiceRecordingState {
        clearClipMetadata()
        state =
            VoiceRecordingState.Recording(
                elapsedMs = 0L,
                waveformSamples = emptyList(),
                isLocked = locked,
            )
        return state
    }

    /**
     * Records a new RMS level sample and elapsed time. Returns `true` if the recording
     * reached [maxDurationMs] and should automatically stop for review.
     */
    fun appendSample(
        level: Float,
        elapsedMs: Long,
    ): Boolean {
        val current = state as? VoiceRecordingState.Recording ?: return false
        val clampedLevel = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f
        val clampedElapsed = elapsedMs.coerceIn(0L, maxDurationMs)
        val updatedSamples = (current.waveformSamples + clampedLevel).takeLast(maxWaveformPoints)
        state =
            current.copy(
                elapsedMs = clampedElapsed,
                waveformSamples = updatedSamples,
            )
        return clampedElapsed >= maxDurationMs
    }

    fun lockRecording(): VoiceRecordingState {
        val current = state as? VoiceRecordingState.Recording ?: return state
        state = current.copy(isLocked = true)
        return state
    }

    /**
     * Transitions from [VoiceRecordingState.Recording] to [VoiceRecordingState.Reviewing]
     * when the recording meets [minDurationMs]. Returns `true` if review started.
     */
    fun stopForReview(
        isMaxDurationReached: Boolean = false,
        durationMs: Long? = null,
    ): Boolean {
        val current = state as? VoiceRecordingState.Recording ?: return false
        val effectiveDuration = (durationMs ?: current.elapsedMs).coerceIn(0L, maxDurationMs)
        return if (effectiveDuration < minDurationMs) {
            clearClipMetadata()
            state = VoiceRecordingState.Error(VoiceRecorderErrorReason.RECORDING_TOO_SHORT)
            false
        } else {
            lastClipDurationMs = effectiveDuration
            lastClipWaveformSamples = current.waveformSamples
            state =
                VoiceRecordingState.Reviewing(
                    durationMs = effectiveDuration,
                    waveformSamples = current.waveformSamples,
                    isMaxDurationReached = isMaxDurationReached,
                )
            true
        }
    }

    /**
     * Transitions directly from [VoiceRecordingState.Recording] to [VoiceRecordingState.Processing]
     * when the recording meets [minDurationMs]. Returns `true` if it can be sent.
     */
    fun requestSend(durationMs: Long? = null): Boolean {
        val current = state as? VoiceRecordingState.Recording ?: return false
        val effectiveDuration = (durationMs ?: current.elapsedMs).coerceIn(0L, maxDurationMs)
        return if (effectiveDuration < minDurationMs) {
            clearClipMetadata()
            state = VoiceRecordingState.Error(VoiceRecorderErrorReason.RECORDING_TOO_SHORT)
            false
        } else {
            lastClipDurationMs = effectiveDuration
            lastClipWaveformSamples = current.waveformSamples
            state = VoiceRecordingState.Processing
            true
        }
    }

    /**
     * Transitions from [VoiceRecordingState.Reviewing] to [VoiceRecordingState.Processing].
     * Returns `true` if the transition succeeded.
     */
    fun sendFromReview(): Boolean {
        val current = state as? VoiceRecordingState.Reviewing ?: return false
        lastClipDurationMs = current.durationMs
        lastClipWaveformSamples = current.waveformSamples
        state = VoiceRecordingState.Processing
        return true
    }

    /**
     * Transitions from [VoiceRecordingState.SendFailed] to [VoiceRecordingState.Processing]
     * to retry uploading the retained recording. Returns `true` if the transition succeeded.
     */
    fun retrySend(): Boolean {
        val current = state as? VoiceRecordingState.SendFailed ?: return false
        lastClipDurationMs = current.durationMs
        lastClipWaveformSamples = current.waveformSamples
        state = VoiceRecordingState.Processing
        return true
    }

    /**
     * Transitions from [VoiceRecordingState.Processing] to [VoiceRecordingState.SendFailed],
     * preserving the recorded duration and waveform for inline preview and retry.
     */
    fun onSendFailed(errorMessage: String): VoiceRecordingState {
        if (state !is VoiceRecordingState.Processing) return state
        state =
            VoiceRecordingState.SendFailed(
                durationMs = lastClipDurationMs,
                waveformSamples = lastClipWaveformSamples,
                errorMessage = errorMessage,
            )
        return state
    }

    fun discard(): VoiceRecordingState {
        clearClipMetadata()
        state = VoiceRecordingState.Idle
        return state
    }

    fun cancel(): VoiceRecordingState = discard()

    fun onSendComplete(): VoiceRecordingState {
        clearClipMetadata()
        state = VoiceRecordingState.Idle
        return state
    }

    fun onError(reason: VoiceRecorderErrorReason): VoiceRecordingState {
        clearClipMetadata()
        state = VoiceRecordingState.Error(reason)
        return state
    }

    fun reset(): VoiceRecordingState = discard()

    private fun clearClipMetadata() {
        lastClipDurationMs = 0L
        lastClipWaveformSamples = emptyList()
    }
}
