package blue.catbird.mls

import blue.catbird.mls.chatv2.CanonicalChatClient
import blue.catbird.mls.chatv2.ChatGatewayException
import blue.catbird.mls.chatv2.CanonicalChatRequestException
import blue.catbird.petrel.generated.BlueCatbirdChatDefsEventEnvelope
import blue.catbird.petrel.generated.BlueCatbirdChatDefsProtocolEventPayload
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatDefsTypingEvent
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationsOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetLeafRecoveryInboxOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetSubscriptionTicketInput
import blue.catbird.petrel.generated.BlueCatbirdChatGetSubscriptionTicketOutput
import blue.catbird.petrel.generated.BlueCatbirdChatSubscribeEventsMessage
import blue.catbird.petrel.runtime.subscription.CborFrame
import blue.catbird.petrel.runtime.subscription.parseBinaryFrame
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * The canonical realtime subscription seam (Task 5).
 *
 * `subscribeEvents` is direct ticketed transport (locked decision D6b): nest
 * never proxies the upgrade. The one-use ticket comes from
 * `blue.catbird.chat.getSubscriptionTicket`, which *is* an ordinary DPoP'd
 * proxied call through nest, and the socket then opens straight against the
 * delivery-service endpoint the ticket names. No DPoP is invented on the
 * upgrade — the ticket is the entire authorization.
 *
 * The ticket binds the inventory session's snapshot event cursor: the server
 * mints only after conversations, pending Welcomes, and the recovery inbox
 * have all reached `hasMore=false` for one inventory session, and the mint
 * rejects any `eventCursor` that is not byte-equal to the session's
 * `snapshotEventCursor`. The inventory session is therefore the resume state:
 * the seam acquires it through the canonical seam
 * (`getConversations` → `getPendingWelcomes` → `getLeafRecoveryInbox` →
 * `getSubscriptionTicket`) and reuses it across reconnects until it goes
 * stale, at which point it is re-acquired.
 *
 * Canonical events use binary ATProto frames: a CBOR header followed by one
 * CBOR body. The header names the full external `blue.catbird.chat.defs`
 * reference. This direct adapter preserves the ticket endpoint and maps those
 * references through the generated DTO serializers.
 */
class CanonicalSubscriptionClient(
    private val canonicalClient: CanonicalChatClient,
    private val didProvider: () -> String?,
    private val deviceIdProvider: ((String) -> String?)? = null,
    private val socketFactory: SubscriptionSocketFactory = DefaultSubscriptionSocketFactory(),
) {

    private fun resolveDeviceId(did: String): String =
        deviceIdProvider?.invoke(did) ?: canonicalClient.actorDeviceId(did)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** The retained inventory session, reused across reconnects until stale. */
    @Volatile
    private var inventorySession: InventorySession? = null

    /**
     * Obtain a one-use short-lived ticket for the current device, bound to the
     * inventory session's snapshot event cursor. A reconnect cursor that differs
     * from the retained snapshot forces a fresh inventory session, so the mint body
     * and direct upgrade carry the same byte-exact cursor.
     */
    suspend fun fetchTicket(resumeCursor: String? = null): SubscriptionTicket {
        val did = didProvider()
            ?: throw CanonicalChatRequestException("No authenticated DID for the subscription ticket")
        var session = inventorySession
        if (session == null || (resumeCursor != null && session.snapshotEventCursor != resumeCursor)) {
            session = acquireInventorySession(did)
        }
        return try {
            mintTicket(did, session).toSubscriptionTicket(session)
        } catch (error: ChatGatewayException) {
            if (!isStaleTicketError(error)) throw error
            invalidateInventorySession()
            val fresh = acquireInventorySession(did)
            mintTicket(did, fresh).toSubscriptionTicket(fresh)
        }
    }

    /** The active inventory session capability token, if one is retained. */
    val currentSessionId: String?
        get() = inventorySession?.inventorySessionId

    /**
     * Acquire a fresh inventory session or return the currently retained capability token.
     */
    suspend fun getOrAcquireInventorySessionId(): String {
        inventorySession?.inventorySessionId?.let { return it }
        val did = didProvider()
            ?: throw CanonicalChatRequestException("No authenticated DID for the inventory session")
        return acquireInventorySession(did).inventorySessionId
    }

    /** Discard the inventory session after a consumed, expired, or cursor-invalid ticket. */
    fun invalidateInventorySession() {
        inventorySession = null
    }

    /** Whether an error means the cached ticket/session cannot be reused. */
    internal fun isStaleTicketError(error: Throwable): Boolean {
        val gatewayException = generateSequence(error) { it.cause }
            .filterIsInstance<ChatGatewayException>()
            .firstOrNull() ?: return false
        return when (gatewayException.error.errorName) {
            "InvalidTicket",
            "TicketExpired",
            "CursorExpired",
            "InventorySessionExpired",
            "InventorySessionMismatch",
            "InventoryIncomplete",
            // Defensive: CursorMismatch, SessionMissing, and SessionBindingMismatch are
            // server-internal repository variants that map to InventorySessionMismatch on
            // the wire (mls-ds/server/src/handlers/chat/subscription.rs:179-188); included
            // defensively in case surfaced directly.
            "CursorMismatch",
            "SessionMissing",
            "SessionBindingMismatch" -> true
            else -> false
        }
    }

    private fun BlueCatbirdChatGetSubscriptionTicketOutput.toSubscriptionTicket(
        session: InventorySession,
    ) = SubscriptionTicket(
        ticket = ticket,
        endpoint = endpoint.toString(),
        expiresAt = expiresAt.value,
        cursor = session.snapshotEventCursor,
    )

    /**
     * Open the direct delivery-service socket with the ticket. The returned
     * flow completes when the socket closes; reconnect/cursor-resume is the
     * caller's responsibility.
     */
    fun subscribe(ticket: SubscriptionTicket): Flow<BlueCatbirdChatSubscribeEventsMessage> {
        val url = buildSubscriptionUrl(ticket)
        return socketFactory.open(url)
    }

    // ------------------------------------------------------------------
    // Inventory session acquisition through the canonical seam
    // ------------------------------------------------------------------

    private suspend fun acquireInventorySession(did: String): InventorySession {
        val actorDeviceId = resolveDeviceId(did)
        // 1. getConversations — first call creates the retained session.
        var pageCursor: String? = null
        var conversations: BlueCatbirdChatGetConversationsOutput? = null
        do {
            val response = canonicalClient.call(
                did = did,
                nsid = "blue.catbird.chat.getConversations",
                method = "GET",
                queryItems = buildList {
                    add("actorDeviceId" to actorDeviceId)
                    add("limit" to "50")
                    pageCursor?.let { add("pageCursor" to it) }
                },
            )
            val page = decode<BlueCatbirdChatGetConversationsOutput>(response.body)
            conversations = page
            pageCursor = page.nextPageCursor
        } while (pageCursor != null && conversations?.hasMore == true)
        val first = conversations
            ?: throw CanonicalChatRequestException("getConversations returned no inventory session")
        val sessionId = first.inventorySessionId
        val snapshotCursor = first.snapshotEventCursor

        // 2. getPendingWelcomes — page until hasMore=false.
        pageCursor = null
        do {
            val response = canonicalClient.call(
                did = did,
                nsid = "blue.catbird.chat.getPendingWelcomes",
                method = "GET",
                queryItems = buildList {
                    add("actorDeviceId" to actorDeviceId)
                    add("inventorySessionId" to sessionId)
                    add("limit" to "50")
                    pageCursor?.let { add("pageCursor" to it) }
                },
            )
            val page = decode<BlueCatbirdChatGetPendingWelcomesOutput>(response.body)
            pageCursor = page.nextPageCursor
        } while (pageCursor != null)

        // 3. getLeafRecoveryInbox — page until hasMore=false.
        pageCursor = null
        do {
            val response = canonicalClient.call(
                did = did,
                nsid = "blue.catbird.chat.getLeafRecoveryInbox",
                method = "GET",
                queryItems = buildList {
                    add("actorDeviceId" to actorDeviceId)
                    add("inventorySessionId" to sessionId)
                    add("limit" to "50")
                    pageCursor?.let { add("pageCursor" to it) }
                },
            )
            val page = decode<BlueCatbirdChatGetLeafRecoveryInboxOutput>(response.body)
            pageCursor = page.nextPageCursor
        } while (pageCursor != null)

        return InventorySession(sessionId, snapshotCursor).also { inventorySession = it }
    }

    private suspend fun mintTicket(did: String, session: InventorySession): BlueCatbirdChatGetSubscriptionTicketOutput {
        val actorDeviceId = resolveDeviceId(did)
        val body = json.encodeToString(
            BlueCatbirdChatGetSubscriptionTicketInput.serializer(),
            BlueCatbirdChatGetSubscriptionTicketInput(
                actorDeviceId = actorDeviceId,
                inventorySessionId = session.inventorySessionId,
                eventCursor = session.snapshotEventCursor,
            ),
        )
        val response = canonicalClient.call(
            did = did,
            nsid = "blue.catbird.chat.getSubscriptionTicket",
            method = "POST",
            body = body.encodeToByteArray(),
        )
        return decode<BlueCatbirdChatGetSubscriptionTicketOutput>(response.body)
    }

    private inline fun <reified T> decode(body: String): T =
        json.decodeFromString<T>(body)

    private data class InventorySession(
        val inventorySessionId: String,
        val snapshotEventCursor: String,
    )
}

/** A one-use subscription ticket minted by `getSubscriptionTicket`. */
data class SubscriptionTicket(
    val ticket: String,
    val endpoint: String,
    val expiresAt: String,
    /** The inventory-session snapshot cursor the ticket is bound to. */
    val cursor: String,
)

/** Opens the direct delivery-service WebSocket for a ticket. */
fun interface SubscriptionSocketFactory {
    fun open(url: String): Flow<BlueCatbirdChatSubscribeEventsMessage>
}

/**
 * Production socket opener for binary canonical subscriptions. Text JSON is
 * rejected as a protocol mismatch; malformed and unsupported frames fail the
 * stream before a message can reach downstream effects or cursor persistence.
 */
class DefaultSubscriptionSocketFactory(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .build(),
) : SubscriptionSocketFactory {
    override fun open(url: String): Flow<BlueCatbirdChatSubscribeEventsMessage> = callbackFlow {
        val request = Request.Builder().url(url).build()
        val webSocket = okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    try {
                        val message = decodeSubscriptionBinaryFrame(bytes.toByteArray())
                        trySend(message)
                    } catch (t: Throwable) {
                        close(t)
                        webSocket.close(1008, "Policy violation")
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val ex = CanonicalSubscriptionProtocolException("Expected a binary canonical subscription frame")
                    close(ex)
                    webSocket.close(1003, "Unsupported data")
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    close()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    close(t)
                }
            }
        )

        awaitClose {
            webSocket.close(1000, "Normal closure")
        }
    }
}

internal class CanonicalSubscriptionProtocolException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** The same frame consumer is used by the live socket and focused wire tests. */
internal fun decodeSubscriptionFrames(frames: Flow<Frame>): Flow<BlueCatbirdChatSubscribeEventsMessage> = flow {
    frames.collect { frame ->
        when (frame) {
            is Frame.Binary -> emit(decodeSubscriptionBinaryFrame(frame.readBytes()))
            is Frame.Text -> throw CanonicalSubscriptionProtocolException("Expected a binary canonical subscription frame")
            else -> Unit // Ktor owns ping, pong, and close handling.
        }
    }
}

/**
 * Decode the two complete CBOR items with Petrel's bounded compatibility
 * parser, then select the generated DTO using the full external type reference.
 * This does not claim deterministic DAG-CBOR validation of every representation.
 */
internal fun decodeSubscriptionBinaryFrame(bytes: ByteArray): BlueCatbirdChatSubscribeEventsMessage {
    return try {
        val frame = parseBinaryFrame(bytes)
            ?: throw CanonicalSubscriptionProtocolException("Malformed canonical subscription frame")
        if (frame !is CborFrame.Message) {
            throw CanonicalSubscriptionProtocolException("Server error on canonical subscription stream")
        }
        if ("\$type" in frame.payload) {
            throw CanonicalSubscriptionProtocolException("Canonical frame type must be carried only in its header")
        }
        // Nested closed-union objects carry their own $type fields, which their
        // generated serializers select before decoding the concrete DTO.
        val json = Json { ignoreUnknownKeys = true }
        when (frame.header.t) {
            "blue.catbird.chat.defs#eventEnvelope" -> {
                val envelope = json.decodeFromJsonElement(BlueCatbirdChatDefsEventEnvelope.serializer(), frame.payload)
                if (envelope.payload is BlueCatbirdChatDefsProtocolEventPayload.Unexpected) {
                    throw CanonicalSubscriptionProtocolException("Unsupported canonical event payload")
                }
                BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope(envelope)
            }
            "blue.catbird.chat.defs#typingEvent" -> BlueCatbirdChatDefsSubscriptionMessage.TypingEvent(
                json.decodeFromJsonElement(BlueCatbirdChatDefsTypingEvent.serializer(), frame.payload),
            )
            else -> throw CanonicalSubscriptionProtocolException("Unsupported canonical subscription type")
        }
    } catch (e: CanonicalSubscriptionProtocolException) {
        throw e
    } catch (e: Exception) {
        throw CanonicalSubscriptionProtocolException("Invalid canonical subscription frame", e)
    }
}

/**
 * Assemble the direct delivery-service URL: the ticket endpoint verbatim,
 * with `ticket` and `cursor` query items appended. The cursor presented on
 * the upgrade must byte-equal the ticket's bound cursor.
 */
internal fun buildSubscriptionUrl(ticket: SubscriptionTicket): String {
    val base = ticket.endpoint.trimEnd('/')
    val query = buildString {
        append('?')
        append(URLEncoder.encode("ticket", "UTF-8"))
        append('=')
        append(URLEncoder.encode(ticket.ticket, "UTF-8"))
        append('&')
        append(URLEncoder.encode("cursor", "UTF-8"))
        append('=')
        append(URLEncoder.encode(ticket.cursor, "UTF-8"))
    }
    return "$base$query"
}
