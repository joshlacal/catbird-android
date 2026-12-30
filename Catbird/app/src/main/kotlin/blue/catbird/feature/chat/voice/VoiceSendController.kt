package blue.catbird.feature.chat.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * ViewModel-scoped owner of an in-flight or failed-awaiting-retry voice clip.
 *
 * Once a [RecordedVoiceClip] is handed to [send], this controller holds exclusive ownership
 * of [RecordedVoiceClip.pcmFile] across screen disposal and recreation:
 * - While [VoiceRecordingState.Processing], screen disposal does not touch the file.
 * - On [VoiceSendOutcome.Sent], [VoiceSendOutcome.Blocked], explicit [discard], replacement
 *   [send], coroutine cancellation, or [clear], the temporary PCM file is deleted deterministically.
 * - On [VoiceSendOutcome.Failed], the clip is retained in [VoiceRecordingState.SendFailed] so
 *   a recreated screen can still preview, [retry], or [discard] it without re-recording.
 */
class VoiceSendController(
    private val scope: CoroutineScope,
    private val performSend: suspend (RecordedVoiceClip) -> VoiceSendOutcome,
) {
    private val lock = Any()
    private val _state = MutableStateFlow<VoiceRecordingState>(VoiceRecordingState.Idle)
    val state: StateFlow<VoiceRecordingState> = _state.asStateFlow()

    private val _sentCount = MutableStateFlow(0L)
    val sentCount: StateFlow<Long> = _sentCount.asStateFlow()

    private var activeSendJob: Job? = null
    private var ownedClip: RecordedVoiceClip? = null
    private var isCleared: Boolean = false

    /** Returns the retained clip when awaiting retry in [VoiceRecordingState.SendFailed]. */
    fun retainedClip(): RecordedVoiceClip? =
        synchronized(lock) {
            ownedClip.takeIf { _state.value is VoiceRecordingState.SendFailed }
        }

    /**
     * Takes exclusive ownership of [clip] and launches an in-flight send in [scope].
     * Returns `true` if the send started, or `false` (after cleaning up [clip]) if rejected.
     */
    fun send(clip: RecordedVoiceClip): Boolean {
        val fileToDeleteBeforeLaunch: File?
        val accepted: Boolean
        val launchedJob: Job?
        synchronized(lock) {
            val existingRunning = activeSendJob?.isActive == true
            val clipReadable = clip.pcmFile.exists() && clip.pcmFile.length() > 0L
            when {
                isCleared || existingRunning -> {
                    fileToDeleteBeforeLaunch = clip.pcmFile
                    accepted = false
                    launchedJob = null
                }
                !clipReadable -> {
                    fileToDeleteBeforeLaunch = clip.pcmFile
                    accepted = false
                    launchedJob = null
                }
                else -> {
                    val previousClip = ownedClip
                    fileToDeleteBeforeLaunch =
                        if (previousClip != null && previousClip.pcmFile != clip.pcmFile) {
                            previousClip.pcmFile
                        } else {
                            null
                        }
                    ownedClip = clip
                    _state.value = VoiceRecordingState.Processing
                    launchedJob = launchSendLocked(clip)
                    accepted = true
                }
            }
        }
        fileToDeleteBeforeLaunch?.let(::cleanupTempVoiceFile)
        launchedJob?.invokeOnCompletion { cause ->
            if (cause != null) {
                finalizeCancelledIfStillOwned(clip)
            }
        }
        return accepted
    }

    /**
     * Retries the retained clip from [VoiceRecordingState.SendFailed].
     * Returns `true` if retry started, or `false` if no valid failed clip is retained.
     */
    fun retry(): Boolean {
        val missingFileToClean: File?
        val launchedClip: RecordedVoiceClip?
        val launchedJob: Job?
        synchronized(lock) {
            val clip = ownedClip
            val canRetry =
                !isCleared &&
                    activeSendJob?.isActive != true &&
                    _state.value is VoiceRecordingState.SendFailed &&
                    clip != null
            when {
                !canRetry -> {
                    missingFileToClean = null
                    launchedClip = null
                    launchedJob = null
                }
                !clip.pcmFile.exists() || clip.pcmFile.length() <= 0L -> {
                    ownedClip = null
                    _state.value = VoiceRecordingState.Idle
                    missingFileToClean = clip.pcmFile
                    launchedClip = null
                    launchedJob = null
                }
                else -> {
                    missingFileToClean = null
                    launchedClip = clip
                    _state.value = VoiceRecordingState.Processing
                    launchedJob = launchSendLocked(clip)
                }
            }
        }
        missingFileToClean?.let(::cleanupTempVoiceFile)
        if (launchedJob != null && launchedClip != null) {
            launchedJob.invokeOnCompletion { cause ->
                if (cause != null) {
                    finalizeCancelledIfStillOwned(launchedClip)
                }
            }
            return true
        }
        return false
    }

    /**
     * Discards a failed clip (or cancels an active send) and deterministically deletes its file.
     */
    fun discard() {
        val fileToDelete: File?
        val jobToCancel: Job?
        synchronized(lock) {
            val runningJob = activeSendJob?.takeIf { it.isActive }
            if (runningJob != null) {
                jobToCancel = runningJob
                fileToDelete = null
            } else {
                jobToCancel = null
                fileToDelete = ownedClip?.pcmFile
                ownedClip = null
                _state.value = VoiceRecordingState.Idle
            }
        }
        jobToCancel?.cancel()
        fileToDelete?.let(::cleanupTempVoiceFile)
    }

    /**
     * Releases ownership on ViewModel clearance: cancels any in-flight send (whose completion
     * handler deletes the file once execution exits) and immediately deletes any retained
     * failed clip.
     */
    fun clear() {
        val fileToDelete: File?
        val jobToCancel: Job?
        synchronized(lock) {
            isCleared = true
            val runningJob = activeSendJob?.takeIf { it.isActive }
            if (runningJob != null) {
                jobToCancel = runningJob
                fileToDelete = null
            } else {
                jobToCancel = null
                fileToDelete = ownedClip?.pcmFile
                ownedClip = null
                _state.value = VoiceRecordingState.Idle
            }
        }
        jobToCancel?.cancel()
        fileToDelete?.let(::cleanupTempVoiceFile)
    }

    private fun launchSendLocked(clip: RecordedVoiceClip): Job {
        val job =
            scope.launch {
                var outcome: VoiceSendOutcome? = null
                try {
                    outcome = performSend(clip)
                } finally {
                    finalizeSend(clip, outcome)
                }
            }
        if (ownedClip === clip && job.isActive) {
            activeSendJob = job
        }
        return job
    }

    private fun finalizeSend(
        clip: RecordedVoiceClip,
        outcome: VoiceSendOutcome?,
    ) {
        val fileToDelete: File?
        synchronized(lock) {
            if (ownedClip !== clip) {
                return
            }
            activeSendJob = null
            when (outcome) {
                VoiceSendOutcome.Sent -> {
                    ownedClip = null
                    _state.value = VoiceRecordingState.Idle
                    _sentCount.value += 1L
                    fileToDelete = clip.pcmFile
                }
                VoiceSendOutcome.Blocked, null -> {
                    ownedClip = null
                    _state.value = VoiceRecordingState.Idle
                    fileToDelete = clip.pcmFile
                }
                is VoiceSendOutcome.Failed -> {
                    if (isCleared) {
                        ownedClip = null
                        _state.value = VoiceRecordingState.Idle
                        fileToDelete = clip.pcmFile
                    } else {
                        _state.value =
                            VoiceRecordingState.SendFailed(
                                durationMs = clip.durationMs,
                                waveformSamples = clip.waveformSamples,
                                errorMessage = outcome.errorMessage,
                            )
                        fileToDelete = null
                    }
                }
            }
        }
        fileToDelete?.let(::cleanupTempVoiceFile)
    }

    private fun finalizeCancelledIfStillOwned(clip: RecordedVoiceClip) {
        val fileToDelete: File?
        synchronized(lock) {
            if (ownedClip !== clip) {
                return
            }
            activeSendJob = null
            ownedClip = null
            _state.value = VoiceRecordingState.Idle
            fileToDelete = clip.pcmFile
        }
        fileToDelete?.let(::cleanupTempVoiceFile)
    }
}
