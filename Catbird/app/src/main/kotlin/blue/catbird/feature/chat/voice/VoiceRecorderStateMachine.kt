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

    data object Processing : VoiceRecordingState

    data class Error(
        val reason: VoiceRecorderErrorReason,
    ) : VoiceRecordingState
}

enum class VoiceRecorderErrorReason {
    PERMISSION_DENIED,
    RECORDING_TOO_SHORT,
    RECORDER_UNAVAILABLE,
    SEND_FAILED,
}

/**
 * Pure state machine governing voice message recording lifecycle, live waveform history,
 * lock/cancel semantics, minimum duration validation, and max-duration capping.
 */
class VoiceRecorderStateMachine(
    private val minDurationMs: Long = MIN_VOICE_DURATION_MS,
    private val maxDurationMs: Long = MAX_VOICE_DURATION_MS,
    private val maxWaveformPoints: Int = 48,
) {
    var state: VoiceRecordingState = VoiceRecordingState.Idle
        private set

    fun startRecording(locked: Boolean = false): VoiceRecordingState {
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
     * reached [maxDurationMs] and should automatically stop and send.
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
     * Transitions from [VoiceRecordingState.Recording] to [VoiceRecordingState.Processing]
     * when the recording meets [minDurationMs]. Returns `true` if it can be sent.
     */
    fun requestSend(): Boolean {
        val current = state as? VoiceRecordingState.Recording
        val canSend =
            when {
                current == null -> false
                current.elapsedMs < minDurationMs -> {
                    state = VoiceRecordingState.Error(VoiceRecorderErrorReason.RECORDING_TOO_SHORT)
                    false
                }
                else -> {
                    state = VoiceRecordingState.Processing
                    true
                }
            }
        return canSend
    }

    fun cancel(): VoiceRecordingState {
        state = VoiceRecordingState.Idle
        return state
    }

    fun onSendComplete(): VoiceRecordingState {
        state = VoiceRecordingState.Idle
        return state
    }

    fun onError(reason: VoiceRecorderErrorReason): VoiceRecordingState {
        state = VoiceRecordingState.Error(reason)
        return state
    }

    fun reset(): VoiceRecordingState {
        state = VoiceRecordingState.Idle
        return state
    }
}
