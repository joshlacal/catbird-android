package blue.catbird.mls

import blue.catbird.mls.chatv2.CanonicalChatClient
import blue.catbird.mls.chatv2.ChatGatewayException
import blue.catbird.mls.chatv2.CanonicalChatRequestException
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatGetConversationsOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetLeafRecoveryInboxOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetPendingWelcomesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatGetSubscriptionTicketInput
import blue.catbird.petrel.generated.BlueCatbirdChatGetSubscriptionTicketOutput
import blue.catbird.petrel.generated.BlueCatbirdChatSubscribeEventsMessage
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import java.net.URLEncoder

/**
 * The canonical realtime subscription seam (Task 5).
 *
 * `subscribeEvents` is direct ticketed transport (locked decision D6b): nest
 * never proxies the upgrade. The one-use ticket comes from
 * `blue.catbird.chat.getSubscriptionTicket`, which is an ordinary standard
 * AppView call through Nest/PDS, and the socket then opens straight against
 * the delivery-service endpoint the ticket names. The ticket is the entire
 * upgrade authorization.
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
 * The delivery service streams text-JSON frames (`$type`-tagged
 * `blue.catbird.chat.defs#eventEnvelope` / `#typingEvent`), so the socket is
 * opened directly here rather than through the generated
 * `subscribeEvents` helper, whose transport skips text frames.
 */
class CanonicalSubscriptionClient(
    private val canonicalClient: CanonicalChatClient,
    private val didProvider: () -> String?,
    private val deviceIdProvider: (String) -> String?,
    private val socketFactory: SubscriptionSocketFactory = DefaultSubscriptionSocketFactory(),
) {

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

    /** Discard the inventory session after a consumed, expired, or cursor-invalid ticket. */
    fun invalidateInventorySession() {
        inventorySession = null
    }

    /** Whether an error means the cached ticket/session cannot be reused. */
    internal fun isStaleTicketError(error: Throwable): Boolean =
        when ((error as? ChatGatewayException)?.error?.errorName) {
            "InvalidTicket",
            "TicketExpired",
            "CursorExpired",
            "InventorySessionExpired" -> true
            else -> false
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
        val actorDeviceId = deviceIdProvider(did)
            ?: throw CanonicalChatRequestException("No enrolled MLS device for subscription inventory")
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
        val actorDeviceId = deviceIdProvider(did)
            ?: throw CanonicalChatRequestException("No enrolled MLS device for subscription ticket")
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
 * Production socket opener. The delivery service streams text-JSON frames
 * (`$type`-tagged `blue.catbird.chat.defs#eventEnvelope` / `#typingEvent`),
 * so this opens the ktor WebSocket directly and decodes each text frame with
 * the generated subscription-message serializer.
 */
class DefaultSubscriptionSocketFactory : SubscriptionSocketFactory {
    override fun open(url: String): Flow<BlueCatbirdChatSubscribeEventsMessage> = flow {
        val client = HttpClient(Android) {
            install(WebSockets)
        }
        try {
            client.webSocket(url) {
                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        decodeSubscriptionTextFrame(frame.readText())?.let { emit(it) }
                    }
                }
            }
        } finally {
            client.close()
        }
    }
}

/**
 * Decode one delivery-service text frame into a canonical subscription
 * message. Returns `null` for malformed or unrecognized frames.
 */
internal fun decodeSubscriptionTextFrame(text: String): BlueCatbirdChatSubscribeEventsMessage? {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    return try {
        json.decodeFromString<BlueCatbirdChatSubscribeEventsMessage>(text)
    } catch (e: Exception) {
        null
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
        append(URLEncoder.encode("ticket", Charsets.UTF_8))
        append('=')
        append(URLEncoder.encode(ticket.ticket, Charsets.UTF_8))
        append('&')
        append(URLEncoder.encode("cursor", Charsets.UTF_8))
        append('=')
        append(URLEncoder.encode(ticket.cursor, Charsets.UTF_8))
    }
    return "$base$query"
}
