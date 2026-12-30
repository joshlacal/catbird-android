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
    private data class TrackedTranslation(
        val token: Long,
        val sourceText: String,
        val job: Job?,
    )

    private val stateLock = Any()
    private var isDisposed = false
    private var nextToken = 0L
    private var activeSourceTexts: Map<String, String>? = null
    private val tracked = mutableMapOf<String, TrackedTranslation>()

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
        val token: Long
        lateinit var job: Job
        val previousJob: Job?
        synchronized(stateLock) {
            val active = activeSourceTexts
            if (isDisposed || (active != null && active[messageId] != text)) return
            token = ++nextToken
            previousJob = tracked[messageId]?.job
            job =
                scope.launch(start = CoroutineStart.LAZY) {
                    val stillCurrent =
                        synchronized(stateLock) {
                            !isDisposed && tracked[messageId]?.token == token
                        }
                    if (!stillCurrent) return@launch
                    try {
                        service.translate(
                            key = key,
                            text = text,
                            sourceLangHints = emptyList(),
                        )
                    } finally {
                        val shouldClear =
                            synchronized(stateLock) {
                                val current = tracked[messageId]
                                if (current != null && current.token == token) {
                                    tracked[messageId] = current.copy(job = null)
                                    isDisposed
                                } else {
                                    current == null
                                }
                            }
                        if (shouldClear) {
                            service.clear(key)
                        }
                    }
                }
            tracked[messageId] = TrackedTranslation(token = token, sourceText = text, job = job)
        }
        previousJob?.cancel()
        job.start()
    }

    /**
     * Reconciles active translatable messages in the open chat. Any tracked translation whose
     * message left [activeMessageTexts] (removed, expired, deleted, or unavailable) or whose
     * source text changed is immediately invalidated and its in-flight job is cancelled.
     */
    fun syncActiveMessages(activeMessageTexts: Map<String, String>) {
        val jobsToCancel = mutableListOf<Job>()
        val keysToClear = mutableListOf<String>()
        synchronized(stateLock) {
            if (isDisposed) return
            activeSourceTexts = HashMap(activeMessageTexts)
            val iterator = tracked.entries.iterator()
            while (iterator.hasNext()) {
                val (messageId, entry) = iterator.next()
                if (activeMessageTexts[messageId] != entry.sourceText) {
                    entry.job?.let { jobsToCancel.add(it) }
                    keysToClear.add(translationKey(messageId))
                    iterator.remove()
                }
            }
        }
        jobsToCancel.forEach { it.cancel() }
        if (keysToClear.isNotEmpty()) {
            val service = translationService ?: return
            keysToClear.forEach { service.clear(it) }
        }
    }

    fun clear(messageId: String) {
        val key = translationKey(messageId)
        val jobToCancel =
            synchronized(stateLock) {
                tracked.remove(messageId)?.job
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
            activeSourceTexts = null
            jobsToCancel = tracked.values.mapNotNull { it.job }
            keysToClear = tracked.keys.map { translationKey(it) }
            tracked.clear()
        }
        jobsToCancel.forEach { it.cancel() }
        val service = translationService ?: return
        keysToClear.forEach { service.clear(it) }
    }

    companion object {
        private val NEXT_INSTANCE_ID = AtomicLong(0L)
    }
}
