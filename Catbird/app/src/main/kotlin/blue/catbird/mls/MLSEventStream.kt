package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.ReactionEntity
import java.util.Date
import blue.catbird.petrel.client.MlsChatGroupResetEvent
import blue.catbird.petrel.client.MlsChatResetRequestedEvent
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
                    // Flow completed normally (ws closed by server). Two cases:
                    // 1. Productive close (events received): legitimate rotation —
                    //    sleep INITIAL_BACKOFF_MS with jitter and reconnect.
                    // 2. Empty close (no events): server rejected us (auth fail,
                    //    no group membership, rate limit, etc.). Treat like an
                    //    error — keep growing backoff so we don't hammer.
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

    /**
     * Persist the server-announced reset target so `MLSRecoveryManager` can
     * drive an External Commit against the *new* group_id rather than the
     * now-tombstoned old one. Public for unit-test access — the dispatcher
     * calls this and then triggers a sync.
     *
     * Note: we deliberately do not call `bridge.handleGroupReset` from here.
     * `MLSPlatformLayer.markResetPending` remains the canonical recovery entry
     * point; duplicating that side-effect would bypass the reconciler's
     * lastKnownResetGeneration bookkeeping.
     */
    internal suspend fun handleGroupResetEvent(payload: MlsChatGroupResetEvent) {
        Timber.w(
            "MLSEventStream: groupResetEvent convo=${payload.convoId} " +
                "newGroupId=${payload.newGroupId.take(16)}… " +
                "gen=${payload.resetGeneration} — flagging reset_pending",
        )
        val tenantDid = requireEventTenant(payload.convoId)
        persistResetAuthority(
            tenantDid = tenantDid,
            conversationId = payload.convoId,
            newGroupIdHex = payload.newGroupId,
            generation = payload.resetGeneration,
        )
    }

    /**
     * Phase 2.5: handle an indirect-trigger `resetRequestedEvent` from the
     * realtime stream. Mirrors [handleGroupResetEvent] structurally (cursor
     * update happens in the dispatcher; we own logging + persistence here)
     * but the body differs because Phase 2.5 introduces a Rust-side bridge
     * call.
     *
     * Two side effects, in order:
     *
     * 1. `OrchestratorBridge.recordResetRequested(...)` — tells the Rust
     *    orchestrator about the request so it can pre-stage `ResetPending`
     *    state. When `expectedNewMlsGroupId` is null (the common indirect
     *    path per Phase 2.5 §1: indirect triggers never mint client-visible
     *    material), Rust mints a fresh client-side UUIDv4-style 32-hex-char
     *    candidate id for the race-bootstrap. The server-side
     *    `crypto_sessions UNIQUE (conversation_id, generation)` constraint
     *    serializes the winner; race losers see HTTP 409 `AlreadyBootstrapped`
     *    and drop their pre-bootstrap MLS state cleanly.
     *
     * 2. `conversationDao.setResetPending(...)` — writes the same flag into
     *    Room so [MLSRecoveryManager.runDeferredRecovery] picks up the row
     *    and drives the actual recovery via `orchestrator.handleGroupReset`
     *    on the next sync cycle. Without this DAO write the Rust state would
     *    be flagged but Android's recovery loop would never fire (it reads
     *    `getResetPendingConversations` from Room, not from the Rust
     *    manifest). The DAO write parallels the existing `groupResetEvent`
     *    flow exactly, and always persists a non-null `pendingNewGroupId`
     *    so Kotlin and Rust agree on the first-responder bootstrap target.
     *
     * Note: we deliberately do not call `bridge.handleGroupReset` from here.
     * That belongs to the deferred-recovery loop, where retry/cooldown
     * bookkeeping lives.
     *
     * Idempotency is enforced server-side and inside `recordResetRequested`:
     * if the conversation is already RESET_PENDING at the same
     * `resetGeneration`, the FFI call is a logged no-op. Both the global
     * (AppState) and per-convo (DetailView) WS subscriptions deliver this
     * event for active conversations, so duplicate calls are routine.
     *
     * Internal for unit-test access — the dispatcher calls this and then
     * triggers a sync.
     */
    internal suspend fun handleResetRequestedEvent(payload: MlsChatResetRequestedEvent) {
        // Graft item 5: authorize BEFORE the Rust mutation below, and carry
        // the same tenant into the Room CAS afterwards. A stale event — one
        // delivered across an account switch — must not touch either store.
        val tenantDid = requireEventTenant(payload.convoId)
        // Resolve the candidate group id ONCE so the FFI bridge call and the
        // Room write agree on the bootstrap target. If the server supplied
        // `expectedNewMlsGroupId`, use it. Otherwise mint a fresh client-side
        // UUIDv4-style 32-hex-char candidate here, mirroring iOS's
        // `Self.mintCandidateGroupIdHex()` in
        // `MLSConversationManager.handleResetRequested`.
        //
        // Why mint Kotlin-side instead of relying on Rust's internal mint?
        // `record_reset_requested(expected = None)` will mint internally and
        // persist `ResetPending{minted_a}`. But Kotlin then has to write
        // `pendingNewGroupId` so `MLSRecoveryManager.runDeferredRecovery` can
        // call `orchestrator.handleGroupReset(convoId, NEW_GROUP_ID, gen)`.
        // Without a known candidate Kotlin would fall back to
        // `conversation.groupId.toHex()` (the OLD tombstoned id), and
        // `handle_group_reset → record_group_reset` would OVERWRITE Rust's
        // `ResetPending{minted_a}` with `ResetPending{old}` — making the
        // bootstrap target the wrong group. Minting here and passing the
        // SAME candidate to both `recordResetRequested` and
        // `setResetPending` keeps Rust's `ResetPending` and Kotlin's
        // `pendingNewGroupId` aligned.
        val candidateGroupIdHex = payload.expectedNewMlsGroupId
            ?.takeIf { it.isNotEmpty() }
            ?: mintCandidateGroupIdHex()

        Timber.w(
            "MLSEventStream: resetRequestedEvent convo=${payload.convoId} " +
                "cryptoSession=${payload.cryptoSessionId.take(16)}… " +
                "gen=${payload.generation} trigger=${payload.trigger} " +
                "eventId=${payload.requestEventId.take(16)}… " +
                "expectedNewGroupId=${candidateGroupIdHex.take(16)}… " +
                "(serverSupplied=${payload.expectedNewMlsGroupId != null}) " +
                "— flagging reset_pending",
        )

        // 1. Tell the Rust orchestrator. recordResetRequested is idempotent at
        //    the (conversation_id, generation) granularity, and we always pass
        //    a non-null candidate so Rust skips its internal mint and uses
        //    ours. This guarantees the Rust ResetPending payload's
        //    new_group_id matches the value Kotlin is about to write into
        //    pendingNewGroupId.
        try {
            withContext(Dispatchers.IO) {
                guardFfi("Orchestrator.recordResetRequested") {
                    mlsClient.getOrchestrator().recordResetRequested(
                        convoId = payload.convoId,
                        cryptoSessionId = payload.cryptoSessionId,
                        resetGeneration = payload.generation,
                        trigger = payload.trigger,
                        requestEventId = payload.requestEventId,
                        expectedNewMlsGroupIdHex = candidateGroupIdHex,
                    )
                }
            }
        } catch (e: Exception) {
            // Don't propagate — the DAO write below still gives the recovery
            // loop a row to process. record_group_reset (called by
            // handle_group_reset later) will (re-)persist the same candidate
            // we wrote into pendingNewGroupId, so a missed first call here is
            // self-healing on the next deferred-recovery pass.
            Timber.w(
                e,
                "MLSEventStream: recordResetRequested FFI failed for " +
                    "convo=${payload.convoId} gen=${payload.generation} — " +
                    "continuing with DAO write so deferred recovery still picks it up",
            )
        }

        // 2. Flip the Room flag so MLSRecoveryManager.runDeferredRecovery
        //    sees the row on the next sync tick. We always write a non-null
        //    pendingNewGroupId — never null — so MLSRecoveryManager doesn't
        //    fall back to the OLD groupId.
        persistResetAuthority(
            tenantDid = tenantDid,
            conversationId = payload.convoId,
            newGroupIdHex = candidateGroupIdHex,
            generation = payload.generation,
        )
    }

    /**
     * Graft item 5: resolve and check the tenant before ANY state is mutated.
     *
     * The reset writers reached from here were unbound — keyed on
     * `conversationID` alone — so a stale event delivered after an account
     * switch could publish reset authority into another account's row. This
     * resolves the authenticated DID once and proves the conversation belongs
     * to it, and the same DID is then carried into the Room CAS.
     */
    private suspend fun requireEventTenant(conversationId: String): String {
        val tenantDid = sessionManager.getSession()?.did
            ?: error("reset event has no authenticated tenant")
        check(conversationDao.getConversationForUser(conversationId, tenantDid) != null) {
            "reset conversation is not available for the authenticated tenant"
        }
        return tenantDid
    }

    /**
     * Commit the same complete, tenant-bound reset tuple the UniFFI callback
     * commits (graft item 5). One writer, one shape: full payload, durable
     * rejoin route, monotonic generation.
     */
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
            pendingNewGroupId = newGroupIdHex,
            pendingResetGeneration = generation,
            pendingResetNotifiedAtMs = notifiedAtMs,
        )
        if (updated == 1) return

        // The monotonic predicate rejects stale generations by not matching,
        // so 0 rows is the normal outcome for a duplicate or superseded
        // delivery — both the global (AppState) and per-convo (DetailView) WS
        // subscriptions carry the same reset. Only a row that is BEHIND what
        // we tried to write is a real failure.
        val current = conversationDao.getConversationForUser(conversationId, tenantDid)
        val settled = current != null && (
            (current.resetPending &&
                current.pendingResetGeneration != null &&
                current.pendingResetGeneration >= generation) ||
                current.lastKnownResetGeneration >= generation
            )
        if (!settled) {
            error("reset authority changed during event persistence")
        }
        Timber.d(
            "MLSEventStream: reset for $conversationId at gen $generation was " +
                "stale or already committed — no-op",
        )
    }

    /**
     * Mint a fresh 32-lowercase-hex-char candidate group id for the
     * first-responder bootstrap race. Mirrors iOS's
     * `MLSConversationManager.mintCandidateGroupIdHex()` and Rust's
     * `format!("{:032x}", uuid::Uuid::new_v4().as_u128())` in
     * `record_reset_requested` so all three platforms generate the same
     * shape (UUIDv4-style, hyphens stripped). The race-bootstrap winner
     * is elected by the server's
     * `crypto_sessions UNIQUE (conversation_id, generation)` constraint;
     * race losers see HTTP 409 `AlreadyBootstrapped` and drop their
     * pre-bootstrap state cleanly.
     */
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
