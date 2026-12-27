package blue.catbird.data.feed

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsInteraction
import blue.catbird.petrel.generated.AppBskyFeedSendInteractionsInput
import blue.catbird.petrel.generated.AppBskyFeedSendInteractionsOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class FeedFeedbackError(
    val event: FeedInteractionEvent,
    val postUri: String,
    val statusCode: Int?,
    val message: String,
)

interface FeedFeedbackSession {
    val enabled: Boolean
    val errors: Flow<FeedFeedbackError>

    fun onItemSeen(
        postUri: String,
        feedContext: String?,
        reqId: String?,
    )

    fun send(
        event: FeedInteractionEvent,
        postUri: String,
        feedContext: String?,
        reqId: String?,
    )

    fun flush()
}

data class QueuedInteraction(
    val item: String,
    val event: String,
    val feedContext: String?,
    val reqId: String?,
)

@Singleton
class FeedFeedbackManager internal constructor(
    private val client: ATProtoClient,
    private val scope: CoroutineScope,
    private val flushDelayMs: Long,
    private val retryDelayMs: Long,
    private val maxRetryAttempts: Int,
    private val maxQueueSize: Int,
) {
    @Inject
    constructor(
        client: ATProtoClient,
    ) : this(
        client = client,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        flushDelayMs = DEFAULT_FLUSH_DELAY_MS,
        retryDelayMs = DEFAULT_RETRY_DELAY_MS,
        maxRetryAttempts = DEFAULT_MAX_RETRY_ATTEMPTS,
        maxQueueSize = DEFAULT_MAX_QUEUE_SIZE,
    )

    private val sessions = ConcurrentHashMap<String, FeedFeedbackSessionImpl>()

    fun sessionFor(info: FeedSourceInfo?): FeedFeedbackSession {
        if (info == null || info.generatorDid.isNullOrBlank()) {
            return NoOpFeedFeedbackSession
        }

        val isBskyOwned =
            info.uri in FeedConstants.FEEDBACK_FEEDS ||
                info.creatorDid in FeedConstants.BSKY_FEED_OWNER_DIDS
        val isEnabled = info.acceptsInteractions || isBskyOwned
        if (!isEnabled) {
            return NoOpFeedFeedbackSession
        }

        return sessions.getOrPut(info.uri) {
            FeedFeedbackSessionImpl(
                feedUri = info.uri,
                generatorDid = info.generatorDid,
                isBskyOwned = isBskyOwned,
                client = client,
                scope = scope,
                flushDelayMs = flushDelayMs,
                retryDelayMs = retryDelayMs,
                maxRetryAttempts = maxRetryAttempts,
                maxQueueSize = maxQueueSize,
            )
        }
    }

    internal companion object {
        const val DEFAULT_FLUSH_DELAY_MS = 10_000L
        const val DEFAULT_RETRY_DELAY_MS = 2_000L
        const val DEFAULT_MAX_RETRY_ATTEMPTS = 2
        const val DEFAULT_MAX_QUEUE_SIZE = 100
    }
}

private object NoOpFeedFeedbackSession : FeedFeedbackSession {
    override val enabled: Boolean = false
    override val errors: Flow<FeedFeedbackError> = emptyFlow()

    override fun onItemSeen(
        postUri: String,
        feedContext: String?,
        reqId: String?,
    ) {}

    override fun send(
        event: FeedInteractionEvent,
        postUri: String,
        feedContext: String?,
        reqId: String?,
    ) {}

    override fun flush() {}
}

private class FeedFeedbackSessionImpl(
    private val feedUri: String,
    private val generatorDid: String,
    private val isBskyOwned: Boolean,
    private val client: ATProtoClient,
    private val scope: CoroutineScope,
    private val flushDelayMs: Long,
    private val retryDelayMs: Long,
    private val maxRetryAttempts: Int,
    private val maxQueueSize: Int,
) : FeedFeedbackSession {
    override val enabled: Boolean = true
    private val _errors = MutableSharedFlow<FeedFeedbackError>(extraBufferCapacity = 8)
    override val errors: Flow<FeedFeedbackError> = _errors.asSharedFlow()

    private val seenHistory = ConcurrentHashMap.newKeySet<String>()
    private val queue = LinkedHashMap<QueuedInteraction, Int>()
    private val lock = Any()
    private var flushJob: Job? = null

    private val allowedThirdPartyEvents =
        setOf(
            FeedInteractionEvent.REQUEST_LESS,
            FeedInteractionEvent.REQUEST_MORE,
            FeedInteractionEvent.LIKE,
            FeedInteractionEvent.QUOTE,
            FeedInteractionEvent.REPLY,
            FeedInteractionEvent.REPOST,
            FeedInteractionEvent.SEEN,
        )

    override fun onItemSeen(
        postUri: String,
        feedContext: String?,
        reqId: String?,
    ) {
        if (seenHistory.add(postUri)) {
            send(FeedInteractionEvent.SEEN, postUri, feedContext, reqId)
        }
    }

    override fun send(
        event: FeedInteractionEvent,
        postUri: String,
        feedContext: String?,
        reqId: String?,
    ) {
        if (!isBskyOwned && event !in allowedThirdPartyEvents) {
            return
        }

        val interaction =
            QueuedInteraction(
                item = postUri,
                event = event.token,
                feedContext = feedContext,
                reqId = reqId,
            )

        synchronized(lock) {
            if (interaction !in queue) {
                while (queue.size >= maxQueueSize) {
                    val oldest = queue.keys.firstOrNull() ?: break
                    queue.remove(oldest)
                }
                queue[interaction] = 0
            }
            scheduleFlush(flushDelayMs)
        }
    }

    override fun flush() {
        val batch: List<Pair<QueuedInteraction, Int>>
        synchronized(lock) {
            if (queue.isEmpty()) return
            batch = queue.entries.map { it.key to it.value }
            queue.clear()
            flushJob?.cancel()
            flushJob = null
        }

        scope.launch {
            sendBatch(batch)
        }
    }

    private suspend fun sendBatch(batch: List<Pair<QueuedInteraction, Int>>) {
        try {
            val body = encodeBatch(batch)
            val proxyHeader = if ('#' in generatorDid) generatorDid else "$generatorDid#bsky_fg"
            val response =
                client.networkService.performRequest<AppBskyFeedSendInteractionsOutput>(
                    method = "POST",
                    endpoint = "app.bsky.feed.sendInteractions",
                    headers =
                        mapOf(
                            "Content-Type" to "application/json",
                            "Accept" to "application/json",
                            "atproto-proxy" to proxyHeader,
                        ),
                    body = body,
                )
            if (response.responseCode !in 200..299) {
                val errorMsg = "sendInteractions failed for $feedUri (HTTP ${response.responseCode}: ${response.errorBody})"
                Timber.w(errorMsg)
                handleFailure(
                    batch = batch,
                    isTransient = isTransientStatusCode(response.responseCode),
                    statusCode = response.responseCode,
                    errorMessage = errorMsg,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorMsg = e.message ?: "sendInteractions failed for $feedUri"
            Timber.w(e, "sendInteractions failed for $feedUri")
            handleFailure(
                batch = batch,
                isTransient = true,
                statusCode = null,
                errorMessage = errorMsg,
            )
        }
    }

    private fun encodeBatch(batch: List<Pair<QueuedInteraction, Int>>): String {
        val inputInteractions =
            batch.map { (interaction, _) ->
                AppBskyFeedDefsInteraction(
                    item = ATProtocolURI(interaction.item),
                    event = interaction.event,
                    feedContext = interaction.feedContext,
                    reqId = interaction.reqId,
                )
            }
        val input =
            AppBskyFeedSendInteractionsInput(
                interactions = inputInteractions,
                feed = if (feedUri.isNotBlank()) ATProtocolURI(feedUri) else null,
            )
        return Json.encodeToString(input)
    }

    private fun handleFailure(
        batch: List<Pair<QueuedInteraction, Int>>,
        isTransient: Boolean,
        statusCode: Int?,
        errorMessage: String,
    ) {
        val (retryable, exhausted) =
            batch.partition { (_, attempt) -> isTransient && attempt < maxRetryAttempts }

        if (retryable.isNotEmpty()) {
            requeueRetryable(retryable.map { (interaction, attempt) -> interaction to (attempt + 1) })
        }

        emitFeedbackErrors(
            exhausted = exhausted.map { it.first },
            statusCode = statusCode,
            errorMessage = errorMessage,
        )
    }

    private fun requeueRetryable(retryable: List<Pair<QueuedInteraction, Int>>) {
        synchronized(lock) {
            for ((interaction, nextAttempt) in retryable) {
                if (interaction !in queue) {
                    evictOldestIfFull()
                    queue[interaction] = nextAttempt
                }
            }
            scheduleFlush(retryDelayMs)
        }
    }

    private fun evictOldestIfFull() {
        while (queue.size >= maxQueueSize) {
            val oldest = queue.keys.firstOrNull() ?: break
            queue.remove(oldest)
        }
    }

    private fun emitFeedbackErrors(
        exhausted: List<QueuedInteraction>,
        statusCode: Int?,
        errorMessage: String,
    ) {
        for (interaction in exhausted) {
            val event =
                when (interaction.event) {
                    FeedInteractionEvent.REQUEST_LESS.token -> FeedInteractionEvent.REQUEST_LESS
                    FeedInteractionEvent.REQUEST_MORE.token -> FeedInteractionEvent.REQUEST_MORE
                    else -> null
                }
            if (event != null) {
                _errors.tryEmit(
                    FeedFeedbackError(
                        event = event,
                        postUri = interaction.item,
                        statusCode = statusCode,
                        message = errorMessage,
                    ),
                )
            }
        }
    }

    private fun isTransientStatusCode(statusCode: Int): Boolean =
        statusCode == 0 || statusCode == 408 || statusCode == 429 || statusCode >= 500

    private fun scheduleFlush(delayMs: Long) {
        flushJob?.cancel()
        flushJob =
            scope.launch {
                delay(delayMs)
                flush()
            }
    }
}
