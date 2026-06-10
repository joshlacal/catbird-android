package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Layer 3 quarantine event payloads emitted to the UI layer. Mirrors iOS
 * `MLSObserverEvent.conversationQuarantined` / `conversationQuarantineCleared`
 * (`CatbirdMLSCore/.../MLSTypes.swift`). Persistence is handled in [MLSQuarantineObserver]
 * via Room — see ConversationEntity.isQuarantined / quarantineReasonTag /
 * quarantineSinceMs / quarantineSuspectedDids.
 */
sealed class MLSQuarantineUiEvent {
    data class Quarantined(
        val conversationId: String,
        val reason: FfiQuarantineReason,
        val sinceMs: Long,
        val suspectedDids: List<String>,
    ) : MLSQuarantineUiEvent()

    data class Cleared(
        val conversationId: String,
        val via: FfiQuarantineExitReason,
    ) : MLSQuarantineUiEvent()
}

/**
 * WS-5.2 escalation payload: a recovery-critical storage write failed inside
 * this platform layer (e.g. `mark_needs_rejoin` threw). Losing such a write
 * silently cancels deferred recovery across restart, so the Rust orchestrator
 * escalates it through `OrchestratorEventCallback.onRecoveryStorageWriteFailed`
 * instead of swallowing it. `operation` is the Rust storage-trait method name.
 */
data class MLSRecoveryStorageFailureEvent(
    val conversationId: String,
    val operation: String,
    val error: String,
)

/**
 * Listens for Layer 3 quarantine events from the Rust orchestrator and:
 *   1. Persists `(isQuarantined, reasonTag, sinceMs, suspectedDids)` into the
 *      `conversations` table so the banner survives app restart.
 *   2. Re-broadcasts as a `MutableSharedFlow<MLSQuarantineUiEvent>` for
 *      ViewModels that want event-stream semantics (snackbars, transient
 *      effects).
 *
 * Registered with `OrchestratorBridge.setEventCallback` from
 * [MLSClient.ensureContext].
 *
 * **Why an event-callback adapter and not the storage callback?** The Rust
 * core has `MLSStorageBackend::mark_quarantined` / `clear_quarantine`, but the
 * UniFFI surface (`OrchestratorStorageCallback` in
 * `catbird-mls/src/orchestrator_bridge.rs:29`) does not expose those methods.
 * Until the bridge is widened, the event callback is the only persistence
 * hook. The orchestrator's in-memory `RecoveryTracker` rebuilds quarantine
 * state from the next remote message after restart; the persisted columns
 * just keep the UI honest about the user-visible state.
 */
@Singleton
class MLSQuarantineObserver @Inject constructor(
    private val conversationDao: ConversationDao,
) : OrchestratorEventCallback {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Tune to UI consumer count; replay = 0 because the persisted DAO row is
    // the source of truth on cold-start. extraBufferCapacity = 8 absorbs
    // cascade scenarios where multiple convos quarantine at once.
    private val _events = MutableSharedFlow<MLSQuarantineUiEvent>(
        replay = 0,
        extraBufferCapacity = 8,
    )

    /** Hot stream of quarantine state transitions. UI subscribes here for transient effects. */
    val events: SharedFlow<MLSQuarantineUiEvent> = _events.asSharedFlow()

    private val _storageFailures = MutableSharedFlow<MLSRecoveryStorageFailureEvent>(
        replay = 0,
        extraBufferCapacity = 8,
    )

    /**
     * Hot stream of WS-5.2 recovery-storage write failures. Diagnostics /
     * error-state UI subscribes here; the error log below is the always-on
     * floor so the escalation is never silent even with no subscribers.
     */
    val storageFailures: SharedFlow<MLSRecoveryStorageFailureEvent> = _storageFailures.asSharedFlow()

    override fun onConversationQuarantined(
        convoId: String,
        reason: FfiQuarantineReason,
        suspectedDids: List<String>,
    ) {
        val sinceMs = System.currentTimeMillis()
        val reasonTag = reason.toTag()
        Timber.w(
            "MLS quarantine: conversation=$convoId reason=$reasonTag suspectedDids=$suspectedDids",
        )
        ioScope.launch {
            try {
                conversationDao.setQuarantined(
                    conversationID = convoId,
                    reasonTag = reasonTag,
                    sinceMs = sinceMs,
                    suspectedDidsCsv = suspectedDids.joinToString(",").ifEmpty { null },
                )
            } catch (e: Throwable) {
                Timber.e(e, "Failed to persist quarantine state for $convoId")
            }
            _events.emit(
                MLSQuarantineUiEvent.Quarantined(
                    conversationId = convoId,
                    reason = reason,
                    sinceMs = sinceMs,
                    suspectedDids = suspectedDids,
                ),
            )
        }
    }

    override fun onConversationQuarantineCleared(
        convoId: String,
        via: FfiQuarantineExitReason,
    ) {
        Timber.i("MLS quarantine cleared: conversation=$convoId via=$via")
        ioScope.launch {
            try {
                conversationDao.clearQuarantined(conversationID = convoId)
            } catch (e: Throwable) {
                Timber.e(e, "Failed to clear persisted quarantine state for $convoId")
            }
            _events.emit(
                MLSQuarantineUiEvent.Cleared(conversationId = convoId, via = via),
            )
        }
    }

    /**
     * WS-5.2: the Rust orchestrator could not persist a recovery-critical
     * flag through `OrchestratorStorageCallback` (the write threw). The
     * orchestrator keeps running on its in-memory state, but a restart
     * would silently drop the deferred-recovery intent — surface loudly.
     */
    override fun onRecoveryStorageWriteFailed(
        conversationId: String,
        operation: String,
        error: String,
    ) {
        Timber.e(
            "MLS recovery storage write FAILED: conversation=%s operation=%s error=%s — deferred recovery may be lost across restart",
            conversationId,
            operation,
            error,
        )
        ioScope.launch {
            _storageFailures.emit(
                MLSRecoveryStorageFailureEvent(
                    conversationId = conversationId,
                    operation = operation,
                    error = error,
                ),
            )
        }
    }
}

/**
 * Snake_case tag matching `QuarantineReason::tag()` in the Rust core
 * (catbird-mls/src/orchestrator/types.rs). Used both as the DB column value
 * and the UI label key.
 */
fun FfiQuarantineReason.toTag(): String = when (this) {
    FfiQuarantineReason.PEER_BAD_COMMIT -> "peer_bad_commit"
    FfiQuarantineReason.MULTI_PEER_BAD_COMMITS -> "multi_peer_bad_commits"
    FfiQuarantineReason.REPEATED_FRAMING_FAILURES -> "repeated_framing_failures"
}

/**
 * Inverse of [toTag] for rehydrating a persisted reason string into the FFI
 * enum. Returns null when the column holds a tag this binary doesn't know
 * about (forward-compat with future Rust additions).
 */
fun reasonTagToFfi(tag: String?): FfiQuarantineReason? = when (tag) {
    "peer_bad_commit" -> FfiQuarantineReason.PEER_BAD_COMMIT
    "multi_peer_bad_commits" -> FfiQuarantineReason.MULTI_PEER_BAD_COMMITS
    "repeated_framing_failures" -> FfiQuarantineReason.REPEATED_FRAMING_FAILURES
    else -> null
}

/** Human-readable copy for the conversation-detail banner / settings sheet. */
fun FfiQuarantineReason.describe(): String = when (this) {
    FfiQuarantineReason.PEER_BAD_COMMIT ->
        "A participant's device sent an invalid commit"
    FfiQuarantineReason.MULTI_PEER_BAD_COMMITS ->
        "Multiple participants' devices sent invalid commits"
    FfiQuarantineReason.REPEATED_FRAMING_FAILURES ->
        "Repeated invalid messages from one or more participants"
}
