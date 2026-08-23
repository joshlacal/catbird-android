package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.ReactionEntity
import java.util.Date
import blue.catbird.petrel.generated.BlueCatbirdChatDefsResetRequestedEvent
import blue.catbird.petrel.generated.BlueCatbirdChatDefsProtocolEventPayload
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessageError
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessageUnexpected
import blue.catbird.petrel.generated.BlueCatbirdChatSubscribeEventsMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 * `syncEngine.triggerSync(scope)` — which acquires
 * `MLSSyncEngine.syncMutex.tryLock()` and no-ops on re-entry, so redundant
 * kicks are safe.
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
    private val conversationDao: ConversationDao,
    private val reactionDao: ReactionDao,
    private val syncEngine: MLSSyncEngine,
    private val mlsClient: MLSClient,
    private val sessionManager: SessionManager,
    private val subscriptionClient: CanonicalSubscriptionClient,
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
     * durable envelope's `previousCursor` equals that cursor. Not persisted
     * across process death in Phase 1 — the polling loop provides fallback
     * backfill, so a missed cursor just means the next `getConvos` tick does
     * the work.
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
        streamJob = scope.launch {
            var backoff = INITIAL_BACKOFF_MS
            while (isActive) {
                var receivedAny = false
                try {
                    Timber.i("MLSEventStream: minting ticket (cursor=${cursor?.take(16) ?: "null"}…)")
                    val ticket = subscriptionClient.fetchTicket(cursor)
                    Timber.i("MLSEventStream: connecting to ${ticket.endpoint}")
                    subscriptionClient.subscribe(ticket).collect { message ->
                        dispatch(message, scope)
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

    internal suspend fun handleGroupResetEvent(
        convoId: String,
        newGroupId: String,
        resetGeneration: Int,
    ) {
        Timber.w(
            "MLSEventStream: groupResetEvent convo=$convoId " +
                "newGroupId=${newGroupId.take(16)}… " +
                "gen=$resetGeneration — flagging reset_pending",
        )
        val tenantDid = requireEventTenant(convoId)
        persistResetAuthority(
            tenantDid = tenantDid,
            conversationId = convoId,
            newGroupIdHex = newGroupId,
            generation = resetGeneration,
        )
    }

    internal suspend fun handleResetRequestedEvent(
        convoId: String,
        cryptoSessionId: String,
        generation: Int,
        trigger: String,
        requestEventId: String,
        expectedNewMlsGroupId: String?,
    ) {
        val tenantDid = requireEventTenant(convoId)
        val candidateGroupIdHex = expectedNewMlsGroupId
            ?.takeIf { it.isNotEmpty() }
            ?: mintCandidateGroupIdHex()

        Timber.w(
            "MLSEventStream: resetRequestedEvent convo=$convoId " +
                "cryptoSession=${cryptoSessionId.take(16)}… " +
                "gen=$generation trigger=$trigger " +
                "eventId=${requestEventId.take(16)}… " +
                "expectedNewGroupId=${candidateGroupIdHex.take(16)}… " +
                "(serverSupplied=${expectedNewMlsGroupId != null}) " +
                "— flagging reset_pending",
        )

        try {
            withContext(Dispatchers.IO) {
                guardFfi("Orchestrator.recordResetRequested") {
                    mlsClient.getOrchestrator().recordResetRequested(
                        convoId = convoId,
                        cryptoSessionId = cryptoSessionId,
                        resetGeneration = generation,
                        trigger = trigger,
                        requestEventId = requestEventId,
                        expectedNewMlsGroupIdHex = candidateGroupIdHex,
                    )
                }
            }
        } catch (e: Exception) {
            Timber.w(
                e,
                "MLSEventStream: recordResetRequested FFI failed for " +
                    "convo=$convoId gen=$generation — " +
                    "continuing with DAO write so deferred recovery still picks it up",
            )
        }

        persistResetAuthority(
            tenantDid = tenantDid,
            conversationId = convoId,
            newGroupIdHex = candidateGroupIdHex,
            generation = generation,
        )
    }

    internal suspend fun handleResetRequestedEvent(payload: BlueCatbirdChatDefsResetRequestedEvent) {
        handleResetRequestedEvent(
            convoId = payload.conversationId.toString(),
            cryptoSessionId = payload.resetRequestId.toString(),
            generation = 1,
            trigger = "reset_requested",
            requestEventId = payload.resetRequestId.toString(),
            expectedNewMlsGroupId = null,
        )
    }

    private suspend fun requireEventTenant(conversationId: String): String {
        val tenantDid = sessionManager.getSession()?.did
            ?: error("reset event has no authenticated tenant")
        check(conversationDao.getConversationForUser(conversationId, tenantDid) != null) {
            "reset conversation is not available for the authenticated tenant"
        }
        return tenantDid
    }

    private suspend fun persistResetAuthority(
        tenantDid: String,
        conversationId: String,
        newGroupIdHex: String,
        generation: Int,
    ) {
        require(generation >= 0) { "reset generation cannot be negative" }
        require(
            newGroupIdHex.isNotEmpty() &&
                newGroupIdHex.length % 2 == 0 &&
                newGroupIdHex.all { it in '0'..'9' || it in 'a'..'f' },
        ) { "reset group id must be canonical lowercase hex" }

        val notifiedAtMs = System.currentTimeMillis()
        val updated = conversationDao.setResetPendingForUser(
            conversationID = conversationId,
            userDID = tenantDid,
            resetPendingTargetGroupId = newGroupIdHex,
            resetPendingGeneration = generation,
            pendingResetNotifiedAtMs = notifiedAtMs,
        )
        if (updated == 1) return

        val current = conversationDao.getConversationForUser(conversationId, tenantDid)
        if (current != null && current.resetPending && current.resetPendingGeneration == generation &&
            current.resetPendingTargetGroupId != newGroupIdHex
        ) {
            error("Conflicting reset payload for committed generation")
        }
        val targetBytes = newGroupIdHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (current != null && !current.resetPending && current.resetGeneration == generation &&
            !current.groupId.contentEquals(targetBytes)
        ) {
            error("Conflicting reset target for completed generation")
        }
        val settled = current != null && (
            (current.resetPending &&
                current.resetPendingGeneration != null &&
                current.resetPendingGeneration >= generation) ||
                current.resetGeneration >= generation
            )
        if (!settled) {
            error("reset authority changed during event persistence")
        }
        Timber.d(
            "MLSEventStream: reset for $conversationId at gen $generation was " +
                "stale or already committed — no-op",
        )
    }

    private fun mintCandidateGroupIdHex(): String =
        java.util.UUID.randomUUID().toString().replace("-", "").lowercase()

    /**
     * Route a canonical subscription message. Durable envelopes update the
     * resume cursor and kick a sync for state-changing payloads; typing
     * events are dropped pending a dedicated consumer.
     */
    private suspend fun dispatch(message: BlueCatbirdChatSubscribeEventsMessage, scope: CoroutineScope) {
        when (message) {
            is BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope -> {
                val envelope = message.value
                cursor = envelope.cursor
                dispatchPayload(envelope.payload, scope)
            }
            is BlueCatbirdChatDefsSubscriptionMessage.TypingEvent -> {
                // TODO(POST-OPTION-A): expose via a transient StateFlow when
                // the chat typing indicator UI ships.
                Timber.v("MLSEventStream: typingEvent — dropped (no consumer yet)")
            }
            is BlueCatbirdChatDefsSubscriptionMessage.Unexpected -> {
                Timber.d("MLSEventStream: unexpected frame — polling loop covers it")
            }
            is BlueCatbirdChatDefsSubscriptionMessageError -> {
                Timber.w("MLSEventStream: server error ${message.name}: ${message.message}")
            }
            is BlueCatbirdChatDefsSubscriptionMessageUnexpected -> {
                Timber.d("MLSEventStream: unexpected frame — polling loop covers it")
            }
        }
    }

    private suspend fun dispatchPayload(
        payload: BlueCatbirdChatDefsProtocolEventPayload,
        scope: CoroutineScope,
    ) {
        when (payload) {
            is BlueCatbirdChatDefsProtocolEventPayload.MessageAvailableEvent -> {
                Timber.i(
                    "MLSEventStream: messageAvailable convo=${payload.value.conversationId} " +
                        "seq=${payload.value.seq} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.ConversationChangedEvent -> {
                Timber.i(
                    "MLSEventStream: conversationChanged convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.ConversationClosedEvent -> {
                Timber.i(
                    "MLSEventStream: conversationClosed convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.WelcomeAvailableEvent -> {
                Timber.i(
                    "MLSEventStream: welcomeAvailable convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.WelcomeDispositionEvent -> {
                Timber.i(
                    "MLSEventStream: welcomeDisposition welcome=${payload.value.welcomeId} " +
                        "status=${payload.value.status} — kicking sync",
                )
                syncEngine.triggerSync(scope)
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
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.LeafRecoveryEvent -> {
                Timber.i(
                    "MLSEventStream: leafRecovery convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.LeaveRequestEvent -> {
                Timber.i(
                    "MLSEventStream: leaveRequest convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.AccessEndedEvent -> {
                Timber.i(
                    "MLSEventStream: accessEnded convo=${payload.value.conversationId} — kicking sync",
                )
                syncEngine.triggerSync(scope)
            }
            is BlueCatbirdChatDefsProtocolEventPayload.WatermarkEvent -> {
                // Cursor-only notice; no state change to pull.
                Timber.d("MLSEventStream: watermark ${payload.value.issuedAt}")
            }
            is BlueCatbirdChatDefsProtocolEventPayload.Unexpected -> {
                Timber.d("MLSEventStream: unexpected payload — polling loop covers it")
            }
        }
    }
}
