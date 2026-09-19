package blue.catbird.data.feed

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyFeedDefsInteraction
import blue.catbird.petrel.generated.AppBskyFeedSendInteractionsInput
import blue.catbird.petrel.generated.sendInteractions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

interface FeedFeedbackSession {
    val enabled: Boolean
    fun onItemSeen(postUri: String, feedContext: String?, reqId: String?)
    fun send(event: FeedInteractionEvent, postUri: String, feedContext: String?, reqId: String?)
    fun flush()
}

data class QueuedInteraction(
    val item: String,
    val event: String,
    val feedContext: String?,
    val reqId: String?,
)

@Singleton
class FeedFeedbackManager @Inject constructor(
    private val client: ATProtoClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, FeedFeedbackSessionImpl>()

    fun sessionFor(info: FeedSourceInfo?): FeedFeedbackSession {
        if (info == null || info.generatorDid.isNullOrBlank()) {
            return NoOpFeedFeedbackSession
        }

        val isBskyOwned = info.uri in FeedConstants.FEEDBACK_FEEDS ||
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
            )
        }
    }
}

private object NoOpFeedFeedbackSession : FeedFeedbackSession {
    override val enabled: Boolean = false
    override fun onItemSeen(postUri: String, feedContext: String?, reqId: String?) {}
    override fun send(event: FeedInteractionEvent, postUri: String, feedContext: String?, reqId: String?) {}
    override fun flush() {}
}

private class FeedFeedbackSessionImpl(
    private val feedUri: String,
    private val generatorDid: String,
    private val isBskyOwned: Boolean,
    private val client: ATProtoClient,
    private val scope: CoroutineScope,
) : FeedFeedbackSession {

    override val enabled: Boolean = true
    private val seenHistory = ConcurrentHashMap.newKeySet<String>()
    private val queue = LinkedHashSet<QueuedInteraction>()
    private val lock = Any()
    private var flushJob: Job? = null

    private val allowedThirdPartyEvents = setOf(
        FeedInteractionEvent.REQUEST_LESS,
        FeedInteractionEvent.REQUEST_MORE,
        FeedInteractionEvent.LIKE,
        FeedInteractionEvent.QUOTE,
        FeedInteractionEvent.REPLY,
        FeedInteractionEvent.REPOST,
        FeedInteractionEvent.SEEN,
    )

    override fun onItemSeen(postUri: String, feedContext: String?, reqId: String?) {
        if (seenHistory.add(postUri)) {
            send(FeedInteractionEvent.SEEN, postUri, feedContext, reqId)
        }
    }

    override fun send(event: FeedInteractionEvent, postUri: String, feedContext: String?, reqId: String?) {
        if (!isBskyOwned && event !in allowedThirdPartyEvents) {
            return
        }

        val interaction = QueuedInteraction(
            item = postUri,
            event = event.token,
            feedContext = feedContext,
            reqId = reqId,
        )

        synchronized(lock) {
            queue.add(interaction)
            scheduleFlush()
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
            try {
                val inputInteractions = toSend.map {
                    AppBskyFeedDefsInteraction(
                        item = ATProtocolURI(it.item),
                        event = it.event,
                        feedContext = it.feedContext,
                        reqId = it.reqId,
                    )
                }
                val input = AppBskyFeedSendInteractionsInput(
                    interactions = inputInteractions,
                    feed = if (feedUri.isNotBlank()) ATProtocolURI(feedUri) else null,
                )
                // Attempt sendInteractions
                client.app.bsky.feed.sendInteractions(input)
            } catch (e: Exception) {
                Timber.d(e, "sendInteractions failed for $feedUri")
            }
        }
    }

    private fun scheduleFlush() {
        flushJob?.cancel()
        flushJob = scope.launch {
            delay(10_000)
            flush()
        }
    }
}
