package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Spec §7: Real-Time Event Stream.
 * WebSocket connection with DAG-CBOR frames, cursor-based resume,
 * exponential backoff reconnect.
 */
@Singleton
class MLSEventStream @Inject constructor(
    private val httpClient: HttpClient,
    private val conversationDao: ConversationDao,
    private val syncEngine: MLSSyncEngine,
) {
    companion object {
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
    }

    sealed class Event {
        data class NewMessage(val conversationId: String, val messageId: String) : Event()
        data class Typing(val conversationId: String, val senderDid: String) : Event()
        data class MembershipChanged(val conversationId: String) : Event()
        data class GroupReset(val conversationId: String) : Event()
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Event> = _events

    private var streamJob: Job? = null
    private var cursor: String? = null

    fun start(scope: CoroutineScope, serverUrl: String, ticket: String) {
        streamJob?.cancel()
        streamJob = scope.launch {
            var backoff = INITIAL_BACKOFF_MS
            while (isActive) {
                try {
                    connect(serverUrl, ticket)
                    backoff = INITIAL_BACKOFF_MS
                } catch (e: Exception) {
                    Timber.w(e, "Event stream disconnected, reconnecting in ${backoff}ms")
                    delay(backoff)
                    backoff = min(backoff * 2, MAX_BACKOFF_MS)
                }
            }
        }
    }

    fun stop() {
        streamJob?.cancel()
        streamJob = null
    }

    private suspend fun connect(serverUrl: String, ticket: String) {
        val url = buildString {
            append(serverUrl)
            append("/subscribeEvents?ticket=")
            append(ticket)
            cursor?.let { append("&cursor=").append(it) }
        }
        httpClient.webSocket(url) {
            for (frame in incoming) {
                when (frame) {
                    is Frame.Binary -> processEvent(frame.readBytes())
                    is Frame.Text -> processJsonEvent(frame.readBytes().decodeToString())
                    else -> {}
                }
            }
        }
    }

    private suspend fun processEvent(data: ByteArray) {
        // DAG-CBOR decoding — full CBOR implementation will use
        // kotlinx.serialization.cbor.Cbor.decodeFromByteArray.
        // For now, attempt JSON fallback.
        try {
            processJsonEvent(data.decodeToString())
        } catch (e: Exception) {
            Timber.w(e, "Failed to decode event frame")
        }
    }

    private suspend fun processJsonEvent(json: String) {
        try {
            val obj = Json.decodeFromString<JsonObject>(json)
            val type = obj["type"]?.jsonPrimitive?.content ?: return
            val convoId = obj["conversationId"]?.jsonPrimitive?.content

            when (type) {
                "message" -> {
                    convoId?.let {
                        val msgId = obj["messageId"]?.jsonPrimitive?.content ?: ""
                        _events.emit(Event.NewMessage(it, msgId))
                    }
                    syncEngine.triggerSync(kotlinx.coroutines.GlobalScope)
                }
                "typing" -> {
                    convoId?.let {
                        val sender = obj["senderDid"]?.jsonPrimitive?.content ?: ""
                        _events.emit(Event.Typing(it, sender))
                    }
                }
                "membershipChanged" -> {
                    convoId?.let { _events.emit(Event.MembershipChanged(it)) }
                }
                "groupReset" -> {
                    convoId?.let {
                        conversationDao.setResetPending(it, true)
                        _events.emit(Event.GroupReset(it))
                    }
                }
            }

            obj["cursor"]?.jsonPrimitive?.content?.let { cursor = it }
        } catch (e: Exception) {
            Timber.w(e, "Failed to parse event JSON")
        }
    }
}
