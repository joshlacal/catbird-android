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
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

interface FeedFeedbackSession {
    val enabled: Boolean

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
    private val flushDelayMs: Long = DEFAULT_FLUSH_DELAY_MS,
) {
    @Inject
    constructor(client: ATProtoClient) : this(
        client = client,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        flushDelayMs = DEFAULT_FLUSH_DELAY_MS,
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
            )
        }
    }

    internal companion object {
        const val DEFAULT_FLUSH_DELAY_MS = 10_000L
        const val MAX_QUEUE_SIZE = 100
        const val MAX_RETRY_ATTEMPTS = 2
        const val SEND_INTERACTIONS_ENDPOINT = "app.bsky.feed.sendInteractions"
        const val FEED_GENERATOR_SERVICE_FRAGMENT = "bsky_fg"
    }
}

private object NoOpFeedFeedbackSession : FeedFeedbackSession {
    override val enabled: Boolean = false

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
) : FeedFeedbackSession {
    override val enabled: Boolean = true
    private val seenHistory = ConcurrentHashMap.newKeySet<String>()
    private val queue = LinkedHashSet<QueuedInteraction>()
    private val retryCounts = HashMap<QueuedInteraction, Int>()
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
            enqueueLocked(interaction)
            scheduleFlushLocked()
        }
    }

    override fun flush() {
        val toSend: List<QueuedInteraction>
        synchronized(lock) {
            if (queue.isEmpty()) return
            toSend = queue.toList()
            queue.clear()
            flushJob?.cancel()
            flushJob = null
        }

        scope.launch {
            sendBatch(toSend)
        }
    }

    private suspend fun sendBatch(toSend: List<QueuedInteraction>) {
        try {
            val input =
                AppBskyFeedSendInteractionsInput(
                    interactions =
                        toSend.map {
                            AppBskyFeedDefsInteraction(
                                item = ATProtocolURI(it.item),
                                event = it.event,
                                feedContext = it.feedContext,
                                reqId = it.reqId,
                            )
                        },
                    feed = if (feedUri.isNotBlank()) ATProtocolURI(feedUri) else null,
                )
            val body = Json.encodeToString(input)
            val proxyHeader =
                if ('#' in generatorDid) {
                    generatorDid
                } else {
                    "$generatorDid#${FeedFeedbackManager.FEED_GENERATOR_SERVICE_FRAGMENT}"
                }
            val response =
                client.networkService.performRequest<AppBskyFeedSendInteractionsOutput>(
                    method = "POST",
                    endpoint = FeedFeedbackManager.SEND_INTERACTIONS_ENDPOINT,
                    headers =
                        mapOf(
                            "Content-Type" to "application/json",
                            "Accept" to "application/json",
                            "atproto-proxy" to proxyHeader,
                        ),
                    body = body,
                )
            if (response.responseCode in 200..299) {
                clearRetryCounts(toSend)
            } else {
                Timber.w(
                    "sendInteractions failed for %s (HTTP %d): %s",
                    feedUri,
                    response.responseCode,
                    response.errorBody,
                )
                requeueFailed(toSend)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "sendInteractions failed for %s", feedUri)
            requeueFailed(toSend)
        }
    }

    private fun enqueueLocked(interaction: QueuedInteraction) {
        if (interaction in queue) return
        while (queue.size >= FeedFeedbackManager.MAX_QUEUE_SIZE) {
            val oldest = queue.firstOrNull() ?: break
            queue.remove(oldest)
            retryCounts.remove(oldest)
        }
        queue.add(interaction)
    }

    private fun clearRetryCounts(sent: List<QueuedInteraction>) {
        synchronized(lock) {
            for (item in sent) {
                if (item !in queue) {
                    retryCounts.remove(item)
                }
            }
        }
    }

    private fun requeueFailed(failed: List<QueuedInteraction>) {
        synchronized(lock) {
            var requeuedAny = false
            for (item in failed) {
                val attempts = (retryCounts[item] ?: 0) + 1
                if (attempts <= FeedFeedbackManager.MAX_RETRY_ATTEMPTS) {
                    retryCounts[item] = attempts
                    if (item !in queue) {
                        enqueueLocked(item)
                        requeuedAny = true
                    }
                } else {
                    retryCounts.remove(item)
                }
            }
            if (requeuedAny && flushJob == null) {
                scheduleFlushLocked()
            }
        }
    }

    private fun scheduleFlushLocked() {
        flushJob?.cancel()
        flushJob =
            scope.launch {
                delay(flushDelayMs)
                flush()
            }
    }
}
