package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import com.atproto.client.ATProtoClient
import com.atproto.client.MlsChatGroupInfoRefreshRequestedEvent
import com.atproto.client.MlsChatGroupResetEvent
import com.atproto.client.MlsChatInfoEvent
import com.atproto.client.MlsChatMembershipChangeEvent
import com.atproto.client.MlsChatMessageEvent
import com.atproto.client.MlsChatNewDeviceEvent
import com.atproto.client.MlsChatReactionEvent
import com.atproto.client.MlsChatReadditionRequestedEvent
import com.atproto.client.MlsChatReadEvent
import com.atproto.client.MlsChatRealtimeMessage
import com.atproto.client.MlsChatTypingEvent
import com.atproto.client.subscribeEvents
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
    private val syncEngine: MLSSyncEngine,
    private val mlsClient: MLSClient,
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
                try {
                    Timber.i("MLSEventStream: connecting (cursor=${cursor?.take(16) ?: "null"}…)")
                    atProtoClient.blue.catbird.mlschat
                        .subscribeEvents(convoIds = null, cursor = cursor)
                        .collect { message ->
                            dispatch(message, scope)
                            backoff = INITIAL_BACKOFF_MS
                        }
                    // Flow completed normally (ws closed by server). Treat it
                    // as a disconnect and reconnect without burning a backoff
                    // slot — a graceful close usually means the server is
                    // rotating us to a new node.
                    Timber.i("MLSEventStream: remote closed, reconnecting")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Timber.w(e, "MLSEventStream: disconnected, reconnecting in ${backoff}ms")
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
        conversationDao.setResetPending(
            conversationID = payload.convoId,
            resetPending = true,
            pendingNewGroupId = payload.newGroupId,
            pendingResetGeneration = payload.resetGeneration,
        )
    }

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
                val ciphertext = payload.message.ciphertext.data
                val timestamp = payload.message.createdAt.value
                Timber.i(
                    "MLSEventStream: messageEvent convo=$convoId " +
                        "id=$messageId type=${payload.message.messageType ?: "app"} " +
                        "epoch=${payload.message.epoch} — decrypting inline",
                )
                cursor = payload.cursor
                // TODO(#54): the inline-decrypt fast-path via
                // CatbirdClientBridge.processIncoming was removed by the #33/#43
                // UniFFI regen. The replacement lives on OrchestratorBridge
                // (not exposed through MLSClient yet) and accepts a structured
                // FfiIncomingEnvelope. Until #54 wires the new surface, fall
                // through to syncEngine.triggerSync below — messages land on
                // the next sync cycle (~5s latency instead of instant) but
                // correctness is preserved. #54 will restore the fast-path.
                //
                // Backfill via full sync — catches up on commits we
                // haven't yet processed and reconciles epoch/membership.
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
                // TODO(POST-OPTION-A): wire to reaction store + UI StateFlow
                // once ConversationDetailScreen consumes reactions.
                Timber.d(
                    "MLSEventStream: reactionEvent convo=${payload.convoId} " +
                        "msg=${payload.messageId} ${payload.action} ${payload.reaction} — dropped (no consumer yet)",
                )
                cursor = payload.cursor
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
