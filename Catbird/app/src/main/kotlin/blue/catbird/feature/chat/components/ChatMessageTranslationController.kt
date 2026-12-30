package blue.catbird.feature.chat.components

import blue.catbird.services.translation.TranslationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared message translation delegate for Bluesky DM and encrypted MLS ViewModels.
 * Scopes translation keys to the protocol, account DID, conversation ID, and active controller
 * instance, runs on-device ML Kit translation with automatic language detection
 * (`sourceLangHints = emptyList()`), and disposes in-flight work and cached states on cleanup.
 */
internal class ChatMessageTranslationController(
    private val keyPrefix: String,
    private val accountDid: String,
    private val conversationId: String,
    private val translationService: TranslationService?,
    private val scope: CoroutineScope,
    private val instanceId: Long = NEXT_INSTANCE_ID.incrementAndGet(),
) {
    private val stateLock = Any()
    private var isDisposed = false
    private val activeJobs = mutableMapOf<String, Job>()
    private val trackedKeys = mutableSetOf<String>()

    internal fun translationKey(messageId: String): String = "$keyPrefix:$accountDid:$conversationId:$instanceId:$messageId"

    fun observe(messageId: String): Flow<TranslationService.TranslationState> {
        val service = translationService
        val disposed = synchronized(stateLock) { isDisposed }
        return if (service == null || disposed) {
            flowOf(TranslationService.TranslationState.Idle)
        } else {
            service.observeState(translationKey(messageId))
        }
    }

    fun translate(
        messageId: String,
        text: String,
    ) {
        val service = translationService
        if (text.isBlank() || service == null) return
        val key = translationKey(messageId)
        lateinit var job: Job
        val previousJob: Job?
        synchronized(stateLock) {
            if (isDisposed) return
            trackedKeys.add(key)
            previousJob = activeJobs.remove(messageId)
            job =
                scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        service.translate(
                            key = key,
                            text = text,
                            sourceLangHints = emptyList(),
                        )
                    } finally {
                        val shouldClear =
                            synchronized(stateLock) {
                                if (activeJobs[messageId] === job) {
                                    activeJobs.remove(messageId)
                                }
                                isDisposed || key !in trackedKeys
                            }
                        if (shouldClear) {
                            service.clear(key)
                        }
                    }
                }
            activeJobs[messageId] = job
        }
        previousJob?.cancel()
        job.start()
    }

    fun clear(messageId: String) {
        val key = translationKey(messageId)
        val jobToCancel =
            synchronized(stateLock) {
                trackedKeys.remove(key)
                activeJobs.remove(messageId)
            }
        jobToCancel?.cancel()
        translationService?.clear(key)
    }

    fun dispose() {
        val jobsToCancel: List<Job>
        val keysToClear: List<String>
        synchronized(stateLock) {
            if (isDisposed) return
            isDisposed = true
            jobsToCancel = activeJobs.values.toList()
            activeJobs.clear()
            keysToClear = trackedKeys.toList()
            trackedKeys.clear()
        }
        jobsToCancel.forEach { it.cancel() }
        val service = translationService ?: return
        keysToClear.forEach { service.clear(it) }
    }

    companion object {
        private val NEXT_INSTANCE_ID = AtomicLong(0L)
    }
}
