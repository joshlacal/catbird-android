package blue.catbird.feature.chat.voice

import blue.catbird.mls.MlsSdkManager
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
    private val conversationId: String,
    private val currentAccountDid: () -> String,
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

    /**
     * Returns the retained clip when awaiting retry in [VoiceRecordingState.SendFailed] and still
     * owned by the active account and conversation; otherwise discards any stale clip safely.
     */
    fun retainedClip(): RecordedVoiceClip? {
        val staleFileToDelete: File?
        val jobToCancel: Job?
        val result: RecordedVoiceClip?
        synchronized(lock) {
            val clip = ownedClip
            val activeDid = currentAccountDid()
            if (clip != null && !clip.belongsTo(activeDid, conversationId)) {
                val runningJob = activeSendJob?.takeIf { it.isActive }
                if (runningJob != null) {
                    jobToCancel = runningJob
                    staleFileToDelete = null
                } else {
                    jobToCancel = null
                    staleFileToDelete = clip.pcmFile
                    ownedClip = null
                    _state.value = VoiceRecordingState.Idle
                }
                result = null
            } else {
                jobToCancel = null
                staleFileToDelete = null
                result = clip.takeIf { _state.value is VoiceRecordingState.SendFailed }
            }
        }
        jobToCancel?.cancel()
        staleFileToDelete?.let(::cleanupTempVoiceFile)
        return result
    }

    /**
     * Takes exclusive ownership of [clip] tied to the active account and [conversationId], and
     * launches an in-flight send in [scope]. Returns `true` if the send started, or `false`
     * (after cleaning up [clip]) if rejected or owned by a different account/conversation.
     */
    fun send(clip: RecordedVoiceClip): Boolean {
        val filesToDeleteBeforeLaunch = mutableListOf<File>()
        val accepted: Boolean
        val launchedClip: RecordedVoiceClip?
        val launchedJob: Job?
        synchronized(lock) {
            val existingRunning = activeSendJob?.isActive == true
            val clipReadable = clip.pcmFile.exists() && clip.pcmFile.length() > 0L
            val activeDid = currentAccountDid()
            val boundClip = resolveClipForCurrentOwner(clip, activeDid, conversationId)
            val canAccept = !isCleared && !existingRunning && clipReadable
            if (!canAccept || boundClip == null) {
                filesToDeleteBeforeLaunch += clip.pcmFile
                if (boundClip == null && !existingRunning) {
                    val staleOwned = ownedClip
                    if (staleOwned != null && !staleOwned.belongsTo(activeDid, conversationId)) {
                        if (staleOwned.pcmFile != clip.pcmFile) {
                            filesToDeleteBeforeLaunch += staleOwned.pcmFile
                        }
                        ownedClip = null
                        _state.value = VoiceRecordingState.Idle
                    }
                }
                accepted = false
                launchedClip = null
                launchedJob = null
            } else {
                ownedClip?.pcmFile?.takeIf { it != boundClip.pcmFile }?.let(filesToDeleteBeforeLaunch::add)
                ownedClip = boundClip
                _state.value = VoiceRecordingState.Processing
                launchedClip = boundClip
                launchedJob = launchSendLocked(boundClip)
                accepted = true
            }
        }
        filesToDeleteBeforeLaunch.forEach(::cleanupTempVoiceFile)
        if (launchedJob != null && launchedClip != null) {
            launchedJob.invokeOnCompletion { cause ->
                if (cause != null) {
                    finalizeCancelledIfStillOwned(launchedClip)
                }
            }
        }
        return accepted
    }

    /**
     * Retries the retained clip from [VoiceRecordingState.SendFailed] only if the active account
     * and conversation still match the clip's owner. Discards stale clips safely without invoking
     * [performSend].
     */
    fun retry(): Boolean {
        val action = synchronized(lock) { planRetryLocked() }
        action.jobToCancel?.cancel()
        action.fileToClean?.let(::cleanupTempVoiceFile)
        val launchedJob = action.launchedJob
        val launchedClip = action.launchedClip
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

    private fun planRetryLocked(): RetryAction {
        val clip = ownedClip
        val activeDid = currentAccountDid()
        val runningJob = activeSendJob?.takeIf { it.isActive }
        return when {
            clip != null && !clip.belongsTo(activeDid, conversationId) ->
                if (runningJob != null) {
                    RetryAction(jobToCancel = runningJob)
                } else {
                    ownedClip = null
                    _state.value = staleDiscardState(isRetry = true, isCleared = isCleared)
                    RetryAction(fileToClean = clip.pcmFile)
                }
            isCleared || runningJob != null || _state.value !is VoiceRecordingState.SendFailed || clip == null ->
                RetryAction()
            !clip.pcmFile.exists() || clip.pcmFile.length() <= 0L -> {
                ownedClip = null
                _state.value = VoiceRecordingState.Idle
                RetryAction(fileToClean = clip.pcmFile)
            }
            else -> {
                _state.value = VoiceRecordingState.Processing
                RetryAction(launchedClip = clip, launchedJob = launchSendLocked(clip, isRetry = true))
            }
        }
    }

    /**
     * Safely discards any retained or in-flight clip whose owner no longer matches the active
     * account or [conversationId] (e.g., after account switch or sign-out).
     */
    fun discardIfOwnerChanged() {
        val fileToDelete: File?
        val jobToCancel: Job?
        synchronized(lock) {
            val clip = ownedClip ?: return
            if (clip.belongsTo(currentAccountDid(), conversationId)) {
                return
            }
            val runningJob = activeSendJob?.takeIf { it.isActive }
            if (runningJob != null) {
                jobToCancel = runningJob
                fileToDelete = null
            } else {
                jobToCancel = null
                fileToDelete = clip.pcmFile
                ownedClip = null
                _state.value = VoiceRecordingState.Idle
            }
        }
        jobToCancel?.cancel()
        fileToDelete?.let(::cleanupTempVoiceFile)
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

    fun clearError() {
        synchronized(lock) {
            if (_state.value is VoiceRecordingState.Error) {
                _state.value = VoiceRecordingState.Idle
            }
        }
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

    private fun launchSendLocked(
        clip: RecordedVoiceClip,
        isRetry: Boolean = false,
    ): Job {
        val job =
            scope.launch {
                var outcome: VoiceSendOutcome? = null
                try {
                    outcome =
                        if (clip.belongsTo(currentAccountDid(), conversationId)) {
                            performSend(clip)
                        } else {
                            VoiceSendOutcome.Discarded
                        }
                } finally {
                    val fileToDelete = synchronized(lock) { applyFinalizeLocked(clip, outcome, isRetry) }
                    fileToDelete?.let(::cleanupTempVoiceFile)
                }
            }
        if (ownedClip === clip && job.isActive) {
            activeSendJob = job
        }
        return job
    }

    private fun applyFinalizeLocked(
        clip: RecordedVoiceClip,
        outcome: VoiceSendOutcome?,
        isRetry: Boolean,
    ): File? {
        if (ownedClip !== clip) {
            return null
        }
        activeSendJob = null
        val ownerMatches = clip.belongsTo(currentAccountDid(), conversationId)
        return when (outcome) {
            VoiceSendOutcome.Sent -> {
                ownedClip = null
                _state.value = VoiceRecordingState.Idle
                if (!isCleared && ownerMatches) {
                    _sentCount.value += 1L
                }
                clip.pcmFile
            }
            VoiceSendOutcome.Discarded -> {
                ownedClip = null
                _state.value = staleDiscardState(isRetry = isRetry, isCleared = isCleared)
                clip.pcmFile
            }
            VoiceSendOutcome.Blocked, null -> {
                ownedClip = null
                _state.value = VoiceRecordingState.Idle
                clip.pcmFile
            }
            is VoiceSendOutcome.Failed ->
                if (isCleared || !ownerMatches) {
                    ownedClip = null
                    _state.value =
                        if (!ownerMatches) {
                            staleDiscardState(isRetry = isRetry, isCleared = isCleared)
                        } else {
                            VoiceRecordingState.Idle
                        }
                    clip.pcmFile
                } else {
                    _state.value =
                        VoiceRecordingState.SendFailed(
                            durationMs = clip.durationMs,
                            waveformSamples = clip.waveformSamples,
                            errorMessage = outcome.errorMessage,
                        )
                    null
                }
        }
    }

    private data class RetryAction(
        val jobToCancel: Job? = null,
        val fileToClean: File? = null,
        val launchedClip: RecordedVoiceClip? = null,
        val launchedJob: Job? = null,
    )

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

private fun staleDiscardState(
    isRetry: Boolean,
    isCleared: Boolean,
): VoiceRecordingState =
    if (isRetry && !isCleared) {
        VoiceRecordingState.Error(VoiceRecorderErrorReason.ACCOUNT_CHANGED)
    } else {
        VoiceRecordingState.Idle
    }

private fun resolveClipForCurrentOwner(
    clip: RecordedVoiceClip,
    activeAccountDid: String,
    activeConversationId: String,
): RecordedVoiceClip? {
    val canonicalActiveDid = MlsSdkManager.stripDidFragment(activeAccountDid)
    val hasOwnerContext = canonicalActiveDid.isNotBlank() && activeConversationId.isNotBlank()
    val accountMismatch =
        clip.ownerAccountDid.isNotBlank() &&
            !MlsSdkManager.canonicalDidEquals(clip.ownerAccountDid, canonicalActiveDid)
    val conversationMismatch = clip.conversationId.isNotBlank() && clip.conversationId != activeConversationId
    return if (!hasOwnerContext || accountMismatch || conversationMismatch) {
        null
    } else {
        clip.copy(
            ownerAccountDid = canonicalActiveDid,
            conversationId = activeConversationId,
        )
    }
}
