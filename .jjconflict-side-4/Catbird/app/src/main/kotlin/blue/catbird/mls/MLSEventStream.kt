package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.petrel.generated.BlueCatbirdChatDefsProtocolEventPayload
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessageError
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessageUnexpected
import blue.catbird.petrel.generated.BlueCatbirdChatSubscribeEventsMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.random.Random

/**
 * Spec §7: Real-Time Event Stream (ticket-only canonical transport).
 *
 * Consumes `blue.catbird.chat.subscribeEvents` via [CanonicalSubscriptionClient]:
 *   1. Acquires the inventory session through the canonical seam
 *      (`getConversations` → `getPendingWelcomes` → `getLeafRecoveryInbox`).
 *   2. Mints a one-use ticket bound to the session's snapshot event cursor
 *      (`getSubscriptionTicket`).
 *   3. Opens the direct delivery-service socket with `?ticket=…&cursor=…`.
 *   4. Decodes text-JSON frames into canonical subscription messages.
 *
 * The legacy `blue.catbird.mlsChat.subscribeEvents` fallback branch is gone:
 * the canonical stream is the only realtime path. The core architectural
 * point is unchanged — **we do NOT decrypt here**. The Rust orchestrator owns
 * decrypt + persist via its own `getMessages` pull path inside
 * `bridge.sync()`. On every event that implies new server-side state, we call
 * an awaited, account-fenced sync. The global resume cursor is persisted only
 * after that call completes; the shared engine owns per-conversation entry cursors.
 *
 * Canonical events are notification-style: `MessageAvailableEvent` etc. only
 * signal state changes; the client pulls via sync. `ResetRequestedEvent`
 * carries only `resetRequestId` + `conversationId` (NOT the legacy
 * cryptoSessionId/generation/trigger/requestEventId/expectedNewMlsGroupId),
 * so it cannot drive the legacy reset handlers; the polling path
 * (`MLSPlatformLayer` sync detects `serverResetGeneration` bump →
 * `setResetPendingForUser`) is the reset authority.
 *
 * Lifecycle: started from [MLSInitializer.initializeMLS] after the sync loop
 * is running, stopped from [MLSInitializer.onStop] or `shutdownMLS`.
 */
@Singleton
class MLSEventStream @Inject constructor(
    private val syncEngine: MLSSyncEngine,
    private val sessionManager: SessionManager,
    private val subscriptionClient: CanonicalSubscriptionClient,
    private val credentialStore: MLSCredentialStore,
    private val typingIndicatorManager: blue.catbird.data.chat.TypingIndicatorManager? = null,
) {
    companion object {
        /** Starting reconnect delay after a stream failure. */
        const val INITIAL_BACKOFF_MS = 1_000L

        /** Ceiling on exponential backoff between reconnect attempts. */
        const val MAX_BACKOFF_MS = 30_000L
    }

    private var streamJob: Job? = null

    /**
     * In-memory resume cursor. Updated on every received envelope; the ticket
     * mint binds the inventory session's snapshot cursor, and the first
     * durable envelope's `previousCursor` equals that cursor. Persisted to
     * [MLSCredentialStore] keyed by active user DID.
     */
    @Volatile
    private var cursor: String? = null

    /**
     * Start consuming the event stream. Idempotent — calling twice replaces
     * the prior collector job.
     *
     * @param scope Supplied by [MLSInitializer] so the stream dies with auth
     *   state transitions and Activity lifecycle.
     */
    fun start(scope: CoroutineScope) {
        streamJob?.cancel()
        val userDid = sessionManager.getSession()?.did
        cursor = userDid?.let { credentialStore.getEventStreamCursor(it) }
        streamJob = scope.launch {
            var backoff = INITIAL_BACKOFF_MS
            while (isActive) {
                var receivedAny = false
                try {
                    val currentDid = sessionManager.getSession()?.did
                        ?: throw IllegalStateException("Event stream has no authenticated account")
                    if (cursor == null) {
                        cursor = credentialStore.getEventStreamCursor(currentDid)
                    }
                    Timber.i("MLSEventStream: minting ticket (cursor=${cursor?.take(16) ?: "null"}…)")
                    val ticket = subscriptionClient.fetchTicket(cursor)
                    syncEngine.syncWithServer(requiredOwner = currentDid)
                    check(sessionManager.getSession()?.did == currentDid) { "Event stream account changed" }
                    cursor = ticket.cursor
                    credentialStore.saveEventStreamCursor(currentDid, ticket.cursor)
                    Timber.i("MLSEventStream: connecting to ${ticket.endpoint}")
                    subscriptionClient.subscribe(ticket).collect { message ->
                        dispatch(message, currentDid)
                        receivedAny = true
                        backoff = INITIAL_BACKOFF_MS
                    }
                    val sleep = jitter(if (receivedAny) INITIAL_BACKOFF_MS else backoff)
                    if (receivedAny) {
                        Timber.i("MLSEventStream: remote closed after activity, reconnecting in ${sleep}ms")
                    } else {
                        Timber.w("MLSEventStream: remote closed empty, reconnecting in ${sleep}ms (next backoff=${backoff}ms)")
                        backoff = min(backoff * 2, MAX_BACKOFF_MS)
                    }
                    delay(sleep)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    if (subscriptionClient.isStaleTicketError(e)) {
                        subscriptionClient.invalidateInventorySession()
                        sessionManager.getSession()?.did?.let { did ->
                            credentialStore.clearEventStreamCursor(did)
                        }
                        cursor = null
                        Timber.i("MLSEventStream: stale subscription ticket; inventory session invalidated")
                    }
                    val sleep = jitter(backoff)
                    Timber.w(e, "MLSEventStream: disconnected, reconnecting in ${sleep}ms")
                    delay(sleep)
                    backoff = min(backoff * 2, MAX_BACKOFF_MS)
                }
            }
        }
    }

    /** ±25% jitter on the backoff delay to spread reconnects when many devices wake at once. */
    private fun jitter(base: Long): Long {
        val spread = base / 4
        return base + Random.nextLong(-spread, spread + 1)
    }

    fun stop() {
        streamJob?.cancel()
        streamJob = null
    }

    internal fun handleSocketError(code: Int?, reason: String?) {
        val isStale = code == 4401 || code == 401 || code == 403 ||
            reason?.contains("expired", ignoreCase = true) == true ||
            reason?.contains("invalid", ignoreCase = true) == true
        if (isStale) {
            subscriptionClient.invalidateInventorySession()
            sessionManager.getSession()?.did?.let { did ->
                credentialStore.clearEventStreamCursor(did)
            }
            cursor = null
            Timber.i("MLSEventStream: socket error code=$code reason=$reason; invalidated inventory session and cleared cursor")
        }
    }

    /**
     * Route a canonical subscription message. Durable envelopes await shared
     * reconciliation before advancing this account's global notification cursor.
     */
    internal suspend fun dispatch(message: BlueCatbirdChatSubscribeEventsMessage, owner: String) {
        check(sessionManager.getSession()?.did == owner) { "Event stream account changed" }
        when (message) {
            is BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope -> {
                val envelope = message.value
                check(envelope.previousCursor == cursor && envelope.cursor != envelope.previousCursor) { "Event cursor chain changed" }
                dispatchPayload(envelope.payload, owner)
                check(sessionManager.getSession()?.did == owner) { "Event stream account changed" }
                credentialStore.saveEventStreamCursor(owner, envelope.cursor)
                cursor = envelope.cursor
            }
            is BlueCatbirdChatDefsSubscriptionMessage.TypingEvent -> {
                val typing = message.value
                val currentDid = sessionManager.getSession()?.did.orEmpty()
                typingIndicatorManager?.onPeerTypingEvent(
                    convoId = typing.conversationId,
                    senderDid = typing.actorDid.toString(),
                    isTyping = typing.isTyping,
                    currentViewerDid = currentDid,
                )
                Timber.v("MLSEventStream: typingEvent — convo=${typing.conversationId} actor=${typing.actorDid} isTyping=${typing.isTyping}")
            }
            is BlueCatbirdChatDefsSubscriptionMessage.Unexpected -> {
                throw IllegalStateException("Unsupported event stream frame")
            }
            is BlueCatbirdChatDefsSubscriptionMessageError -> {
                Timber.w("MLSEventStream: server error ${message.name}: ${message.message}")
            }
            is BlueCatbirdChatDefsSubscriptionMessageUnexpected -> {
                throw IllegalStateException("Unsupported event stream frame")
            }
        }
    }

    private suspend fun dispatchPayload(
        payload: BlueCatbirdChatDefsProtocolEventPayload,
        owner: String,
    ) {
        when (payload) {
            is BlueCatbirdChatDefsProtocolEventPayload.MessageAvailableEvent -> {
                Timber.i(
                    "MLSEventStream: messageAvailable convo=${payload.value.conversationId} " +
                        "seq=${payload.value.seq} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.ConversationChangedEvent -> {
                Timber.i(
                    "MLSEventStream: conversationChanged convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.ConversationClosedEvent -> {
                Timber.i(
                    "MLSEventStream: conversationClosed convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.WelcomeAvailableEvent -> {
                Timber.i(
                    "MLSEventStream: welcomeAvailable convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.WelcomeDispositionEvent -> {
                Timber.i(
                    "MLSEventStream: welcomeDisposition welcome=${payload.value.welcomeId} " +
                        "status=${payload.value.status} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.ResetRequestedEvent -> {
                // Canonical ResetRequestedEvent carries only resetRequestId +
                // conversationId — NOT the legacy cryptoSessionId/generation/
                // trigger/requestEventId/expectedNewMlsGroupId — so it cannot
                // drive handleResetRequestedEvent. The polling path
                // (MLSPlatformLayer sync detects serverResetGeneration bump →
                // setResetPendingForUser) is the reset authority.
                Timber.i(
                    "MLSEventStream: resetRequested convo=${payload.value.conversationId} " +
                        "request=${payload.value.resetRequestId} — kicking sync (polling path owns reset)",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.LeafRecoveryEvent -> {
                Timber.i(
                    "MLSEventStream: leafRecovery convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.LeaveRequestEvent -> {
                Timber.i(
                    "MLSEventStream: leaveRequest convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.AccessEndedEvent -> {
                Timber.i(
                    "MLSEventStream: accessEnded convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.syncWithServer(requiredOwner = owner)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.WatermarkEvent -> {
                // Cursor-only notice; no state change to pull.
                Timber.d("MLSEventStream: watermark ${payload.value.issuedAt}")
            }
            is BlueCatbirdChatDefsProtocolEventPayload.Unexpected -> {
                throw IllegalStateException("Unsupported durable event payload")
            }
        }
    }
}
