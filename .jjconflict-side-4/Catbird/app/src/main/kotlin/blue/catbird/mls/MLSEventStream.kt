package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.ReactionDao
import blue.catbird.data.local.db.entity.ReactionEntity
import java.util.Date
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.generated.blue
import blue.catbird.petrel.client.MlsChatGroupInfoRefreshRequestedEvent
import blue.catbird.petrel.client.MlsChatGroupResetEvent
import blue.catbird.petrel.client.MlsChatInfoEvent
import blue.catbird.petrel.client.MlsChatMembershipChangeEvent
import blue.catbird.petrel.client.MlsChatMessageEvent
import blue.catbird.petrel.client.MlsChatNewDeviceEvent
import blue.catbird.petrel.client.MlsChatReactionEvent
import blue.catbird.petrel.client.MlsChatReadditionRequestedEvent
import blue.catbird.petrel.client.MlsChatReadEvent
import blue.catbird.petrel.client.MlsChatRealtimeMessage
import blue.catbird.petrel.client.MlsChatResetRequestedEvent
import blue.catbird.petrel.client.MlsChatTypingEvent
import blue.catbird.petrel.client.subscribeEvents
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
 * Spec §7: Real-Time Event Stream (POST-OPTION-A wiring).
 *
 * Consumes `blue.catbird.mlsChat.subscribeEvents` via the petrel-kotlin
 * extension `ATProtoClient.Blue.Catbird.MlsChat.subscribeEvents(...)`, which
 * internally:
 *   1. POSTs to `getSubscriptionTicket` to obtain a JWT + ws endpoint.
 *   2. Opens a ktor WebSocket to that endpoint with `?ticket=…`.
 *   3. Parses text-JSON and DAG-CBOR binary frames into typed
 *      [MlsChatRealtimeMessage] values.
 *
 * Our job is to consume the resulting Flow and route events into the existing
 * Android MLS machinery. The core architectural point: **we do NOT decrypt
 * here**. The Rust orchestrator owns decrypt + persist via its own
 * `getMessages` pull path inside `bridge.sync()`. On every event that implies
 * new server-side state, we call `syncEngine.triggerSync(scope)` — which
 * acquires `MLSSyncEngine.syncMutex.tryLock()` and no-ops on re-entry, so
 * redundant kicks are safe.
 *
 * Net effect vs. polling-only: p50 incoming-message latency drops from ~2.5s
 * (half a polling interval) to ~100ms (server push + decrypt RTT). The
 * correctness contract is unchanged — polling every 5s stays on as a
 * belt-and-suspenders fallback.
 *
 * Lifecycle: started from [MLSInitializer.initializeMLS] after the sync loop
 * is running, stopped from [MLSInitializer.onStop] or `shutdownMLS`.
 */
@Singleton
class MLSEventStream @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val conversationDao: ConversationDao,
    private val reactionDao: ReactionDao,
    private val syncEngine: MLSSyncEngine,
    private val mlsClient: MLSClient,
    private val sessionManager: SessionManager,
) {
    companion object {
        /** Starting reconnect delay after a stream failure. */
        const val INITIAL_BACKOFF_MS = 1_000L

        /** Ceiling on exponential backoff between reconnect attempts. */
        const val MAX_BACKOFF_MS = 30_000L
    }

    private var streamJob: Job? = null

    /**
     * In-memory resume cursor. Updated on every received event; passed to the
     * next `subscribeEvents(..., cursor=...)` call on reconnect. Not persisted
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
                    Timber.i("MLSEventStream: connecting (cursor=${cursor?.take(16) ?: "null"}…)")
                    atProtoClient.blue.catbird.mlsChat
                        .subscribeEvents(convoIds = null, cursor = cursor)
                        .collect { message ->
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
     * Route a realtime message. Events that imply new server state trigger an
     * immediate sync; UI-transient events (typing/reaction/read) are logged
     * and dropped pending a dedicated consumer.
     */
    private suspend fun dispatch(message: MlsChatRealtimeMessage, scope: CoroutineScope) {
        when (message) {
            is MlsChatRealtimeMessage.Event -> dispatchEvent(message, scope)
            is MlsChatRealtimeMessage.Error -> {
                // The extension emits these for server-side error frames and
                // parse failures. Log and continue — the stream itself is
                // still alive.
                Timber.w("MLSEventStream: server error ${message.error}: ${message.message}")
            }
            is MlsChatRealtimeMessage.Unknown -> {
                // Captures event types the petrel-kotlin wrapper doesn't
                // model as typed classes yet: memberJoined, memberLeft,
                // epochAdvanced, conversationUpdated, treeChanged. The
                // polling loop picks up their state changes on the next
                // tick, so we don't need to do anything here.
                Timber.d("MLSEventStream: unknown event type=${message.type} seq=${message.seq}")
            }
        }
    }

    private suspend fun dispatchEvent(
        event: MlsChatRealtimeMessage.Event,
        scope: CoroutineScope,
    ) {
        when (val payload = event.payload) {
            is MlsChatMessageEvent -> {
                val convoId = payload.message.convoId
                val messageId = payload.message.id
                Timber.i(
                    "MLSEventStream: messageEvent convo=$convoId " +
                        "id=$messageId type=${payload.message.messageType ?: "app"} " +
                        "epoch=${payload.message.epoch} — kicking sync",
                )
                cursor = payload.cursor
                // KNOWN GAP: this is the pre-fix state where messageEvent only
                // kicks a sync, but the sync's catch-up filters with
                // Some("commit") (sync.rs:445), so APP MESSAGES NEVER ARRIVE
                // on this device. The inline-decrypt fast-path attempt caused
                // the MLS init scope to cancel mid-flight in field test
                // (debugging in progress). Once that's understood, restore
                // either inline processIncoming or an orchestrator
                // fetchMessages (None message-type filter) call.
                syncEngine.triggerSync(scope)
            }
            is MlsChatMembershipChangeEvent -> {
                Timber.i(
                    "MLSEventStream: membershipChange convo=${payload.convoId} " +
                        "did=${payload.did} action=${payload.action} — kicking sync",
                )
                cursor = payload.cursor
                syncEngine.triggerSync(scope)
            }
            is MlsChatGroupResetEvent -> {
                cursor = payload.cursor
                handleGroupResetEvent(payload)
                syncEngine.triggerSync(scope)
            }
            is MlsChatResetRequestedEvent -> {
                cursor = payload.cursor
                handleResetRequestedEvent(payload)
                syncEngine.triggerSync(scope)
            }
            is MlsChatGroupInfoRefreshRequestedEvent -> {
                Timber.i(
                    "MLSEventStream: groupInfoRefreshRequested convo=${payload.convoId} — kicking sync",
                )
                cursor = payload.cursor
                syncEngine.triggerSync(scope)
            }
            is MlsChatReadditionRequestedEvent -> {
                Timber.i(
                    "MLSEventStream: readditionRequested convo=${payload.convoId} — kicking sync",
                )
                cursor = payload.cursor
                syncEngine.triggerSync(scope)
            }
            is MlsChatInfoEvent -> {
                // Heartbeats, notices, subtype-routed control-plane messages.
                // Routine; log at debug. Update cursor so we don't re-receive
                // the same heartbeat on reconnect.
                Timber.d(
                    "MLSEventStream: infoEvent type=${payload.infoType ?: "(none)"} " +
                        "info=${payload.info}",
                )
                cursor = payload.cursor
            }
            is MlsChatReactionEvent -> {
                cursor = payload.cursor
                val senderDid = payload.did.toString()
                if (payload.action == "add") {
                    reactionDao.insertReaction(
                        ReactionEntity(
                            messageId = payload.messageId,
                            conversationId = payload.convoId,
                            senderDid = senderDid,
                            emoji = payload.reaction,
                            action = payload.action,
                            createdAt = Date()
                        )
                    )
                } else if (payload.action == "remove") {
                    reactionDao.deleteReaction(
                        messageId = payload.messageId,
                        senderDid = senderDid,
                        emoji = payload.reaction
                    )
                }
            }
            is MlsChatTypingEvent -> {
                // TODO(POST-OPTION-A): expose via a transient StateFlow when
                // the chat typing indicator UI ships.
                Timber.v(
                    "MLSEventStream: typingEvent convo=${payload.convoId} " +
                        "did=${payload.did} isTyping=${payload.isTyping} — dropped (no consumer yet)",
                )
                cursor = payload.cursor
            }
            is MlsChatReadEvent -> {
                // TODO(POST-OPTION-A): wire to read-frontier store.
                Timber.d(
                    "MLSEventStream: readEvent convo=${payload.convoId} " +
                        "did=${payload.did} msg=${payload.messageId} — dropped (no consumer yet)",
                )
                cursor = payload.cursor
            }
            is MlsChatNewDeviceEvent -> {
                // Admin-path event: a peer added a new device. Not
                // user-initiated from the Android client; logging only for
                // observability.
                Timber.d(
                    "MLSEventStream: newDeviceEvent convo=${payload.convoId} " +
                        "user=${payload.userDid} device=${payload.deviceId}",
                )
                cursor = payload.cursor
            }
        }
    }
}
