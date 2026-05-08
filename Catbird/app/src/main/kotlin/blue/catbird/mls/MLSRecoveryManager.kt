package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import kotlinx.coroutines.delay
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §8: Recovery State Machine — platform-side driver for RESET_PENDING.
 *
 * Since task #58 landed, the Rust orchestrator sync loop owns commit merging
 * (merge_incoming_commit on HTTP catch-up) and exhaustion escalation (via
 * report_recovery_failure). Platform responsibilities here are narrow:
 *   - Phase 1 (server-initiated reset): call handleGroupReset on the
 *     OrchestratorBridge so Rust can adopt the server's new group_id.
 *   - Phase 2 (client-detected NEEDS_REJOIN): deleted. The Rust side already
 *     retries merges and escalates; the platform only observes the
 *     needsRejoin flag for UI/health surfacing.
 *
 * Room flags still set by Rust via OrchestratorStorageCallback remain
 * load-bearing for UI (ConversationHealth) and shouldn't be removed.
 */
@Singleton
class MLSRecoveryManager @Inject constructor(
    private val mlsClient: MLSClient,
    private val conversationDao: ConversationDao,
    private val sessionManager: SessionManager,
) {
    companion object {
        const val MIN_REJOIN_INTERVAL_MS = 30_000L // Global, across ALL conversations
        const val DEFERRED_PAUSE_MS = 200L // Between conversations

        /**
         * Fallback retry-after window when the server returns 429 without a
         * parseable "Retry after N seconds" body. Matches the Rust orchestrator's
         * global rejoin-interval floor so we don't out-pace its RecoveryTracker.
         */
        private const val DEFAULT_RETRY_AFTER_MS = 30_000L

        // Matches mls-ds commit_group_change.rs:797 ("Retry after {N} seconds.").
        private val RETRY_AFTER_REGEX = Regex("""Retry after (\d+) second""")

        // Matches the Rust orchestrator's RecoveryTracker suppression messages
        // — both "minimum interval (Ns remaining)" and "cooldown active (Ns
        // remaining)" — emitted from catbird-mls/src/orchestrator/recovery.rs
        // around lines 551 / 572. Used to honor the Rust-side gate's exact
        // remaining time instead of stomping our own gate to now() and
        // re-thrashing on the next sync cycle.
        private val RUST_GATE_REMAINING_REGEX = Regex("""\((\d+)s remaining\)""")
    }

    private var lastRejoinAttemptTime = 0L

    /**
     * DEFERRED_RECOVERY per spec §8.5.
     * Called after each sync cycle by MLSSyncEngine.
     */
    suspend fun runDeferredRecovery() {
        if (!mlsClient.isInitialized) return
        val userDid = sessionManager.getSession()?.did ?: return
        val orchestrator = mlsClient.getOrchestrator()

        // Phase 1: Server-initiated resets (highest priority)
        val resetPending = conversationDao.getResetPendingConversations(userDid)
        for (conversation in resetPending) {
            if (!canAttemptRejoin()) {
                Timber.d("Global rejoin cooldown active, deferring reset recovery")
                break
            }
            try {
                // Phase 3 (auto-reset task #11): adopt the server-announced
                // newGroupId from the realtime groupResetEvent — written into
                // pendingNewGroupId by MLSEventStream.handleGroupResetEvent
                // (Phase 1 task #1). Falling back to conversation.groupId.toHex()
                // covers two legacy shapes: (a) in-flight resets from the
                // pre-Phase-1 build still on disk after upgrade, where
                // pendingNewGroupId is null but the reconciler has already
                // upserted the new groupId into ConversationEntity.groupId;
                // (b) any defensive case where the event-stream write was
                // missed but the reconciler's polling path flipped resetPending.
                //
                // handleGroupReset is the deprecated FFI alias kept for backward
                // compat — it composes record_group_reset (which populates
                // Rust's in-memory ConversationState::ResetPending the
                // first-responder bootstrap reads from) and join_or_rejoin
                // (which now drives try_first_responder_bootstrap when both
                // Welcome and GroupInfo are absent post-reset). The deprecation
                // note is about event-handler inline ECommit; this is the
                // deferred-recovery loop, which is exactly where ECommit is
                // supposed to happen.
                val newGroupIdHex = conversation.pendingNewGroupId
                    ?: conversation.groupId.toHex()
                val resetGeneration = conversation.pendingResetGeneration
                    ?: conversation.lastKnownResetGeneration
                Timber.i(
                    "Processing reset for ${conversation.conversationID} " +
                        "→ group ${newGroupIdHex.take(16)}… " +
                        "gen=$resetGeneration " +
                        "(pendingNewGroupId=${conversation.pendingNewGroupId != null})",
                )
                orchestrator.handleGroupReset(
                    conversation.conversationID,
                    newGroupIdHex,
                    resetGeneration,
                )
                conversationDao.clearResetPendingAt(
                    conversationID = conversation.conversationID,
                    generation = resetGeneration,
                )
                conversationDao.markNeedsRejoin(conversation.conversationID, false)
                conversationDao.setRejoinAttempts(conversation.conversationID, 0)
                lastRejoinAttemptTime = System.currentTimeMillis()
            } catch (e: Exception) {
                // Push the global cooldown forward even on failure so we don't
                // hammer the server (or the Rust RecoveryTracker) on the very
                // next tick. 429 in particular tells us to stand down; other
                // failures still benefit from backing off.
                val retryAfterMs = extractRetryAfterMs(e)
                val rustGateRemainingMs = if (retryAfterMs == null) extractRustGateRemainingMs(e) else null
                when {
                    retryAfterMs != null -> {
                        Timber.w(
                            "Reset recovery rate-limited for ${conversation.conversationID} — " +
                                "server asked to wait ${retryAfterMs}ms. Leaving RESET_PENDING, " +
                                "will retry on the next sync cycle.",
                        )
                        // Project the global cooldown so we honor the server's
                        // Retry-After instead of only the 30s floor.
                        lastRejoinAttemptTime = System.currentTimeMillis() +
                            (retryAfterMs - MIN_REJOIN_INTERVAL_MS).coerceAtLeast(0L)
                    }
                    rustGateRemainingMs != null -> {
                        // Rust's RecoveryTracker rejected the rejoin before it
                        // even left the FFI. No real attempt happened, so do
                        // NOT bump our gate to now() — that would thrash both
                        // gates in lockstep and never let either drain. Project
                        // our gate to clear at the same time as Rust's instead.
                        Timber.d(
                            "Rust rejoin gate active for ${conversation.conversationID} " +
                                "(${rustGateRemainingMs}ms remaining). Leaving RESET_PENDING, " +
                                "will retry on the next sync cycle.",
                        )
                        lastRejoinAttemptTime = System.currentTimeMillis() +
                            (rustGateRemainingMs - MIN_REJOIN_INTERVAL_MS).coerceAtLeast(0L)
                    }
                    else -> {
                        Timber.e(e, "Reset recovery failed for ${conversation.conversationID}")
                        lastRejoinAttemptTime = System.currentTimeMillis()
                    }
                }
            }
            delay(DEFERRED_PAUSE_MS)
        }

        // Phase 2 (client-detected NEEDS_REJOIN recovery) is intentionally
        // deleted per tasks #43 / #58 / #61. The Rust orchestrator sync loop
        // now owns:
        //   - merge_incoming_commit on catch-up (sync.rs, task #58)
        //   - escalation via report_recovery_failure after N retries
        //     (orchestrator/recovery.rs, task #43)
        // The needsRejoin flag still gets set by Rust via the markNeedsRejoin
        // callback on OrchestratorStorageCallback — we honor it for UI/health
        // surfacing (ConversationHealth design note) but do NOT act on it
        // here. If local MLS state ends up permanently unrecoverable, Rust
        // will surface that via its own reportRecoveryFailure pathway; the
        // platform's escalation role is to call reportUnrecoverableLocal on
        // the OrchestratorBridge when the user explicitly gives up, which is
        // triggered from UI, not this deferred loop.
    }

    /**
     * Inspect an exception from `orchestrator.handleGroupReset` and, if it
     * represents an HTTP 429 from the gateway or the Rust RecoveryTracker's
     * cooldown path, return the requested retry-after interval in
     * milliseconds. Returns null for all other failure modes.
     *
     * Handles three shapes:
     *   - `OrchestratorBridgeException.ServerException(status=429, body=...)`
     *     — the typed 429 that surfaces when `commit_group_change` or another
     *     endpoint returned 429 with a "Retry after N seconds." body
     *     (mls-ds/.../commit_group_change.rs:797).
     *   - `OrchestratorBridgeException.Api(errorMessage="… status 429 …")` —
     *     429 wrapped as a generic API failure (older error path or a
     *     transport-layer rate-limit).
     *   - Any exception whose message string contains "429" — defensive
     *     fallback for error paths we don't yet recognize, so a future
     *     refactor in the Rust layer can't silently bring the stuck-state
     *     bug back.
     */
    private fun extractRetryAfterMs(e: Throwable): Long? {
        val body = when (e) {
            is OrchestratorBridgeException.ServerException ->
                if (e.status.toInt() == 429) e.body else return null
            is OrchestratorBridgeException.Api ->
                if (e.errorMessage.contains("429")) e.errorMessage else return null
            else -> {
                val msg = e.message ?: return null
                if (!msg.contains("429") && !msg.contains("RateLimited")) return null
                msg
            }
        }
        val seconds = RETRY_AFTER_REGEX.find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
        return (seconds?.times(1000L) ?: DEFAULT_RETRY_AFTER_MS)
    }

    /**
     * Inspect an exception from `orchestrator.handleGroupReset` and, if it
     * came from the Rust RecoveryTracker's gate (no real rejoin attempt
     * actually happened — both per-conversation and global cooldowns short-
     * circuit before any commit), return the remaining cooldown in ms.
     *
     * This is distinct from `extractRetryAfterMs`: a 429 means an attempt
     * went out and the server pushed back. A Rust gate means the attempt
     * was suppressed locally, no network traffic occurred, and the gate
     * already knows exactly how long it will hold. We want to honor that
     * remaining interval rather than re-arm Kotlin's gate to now() and
     * thrash both gates in lockstep on every sync cycle.
     *
     * Matches the Rust messages emitted from
     * catbird-mls/src/orchestrator/recovery.rs:551 / :572:
     *   - "Rejoin suppressed for {convo_id}: cooldown active ({N}s remaining)"
     *   - "Rejoin suppressed for {convo_id}: minimum interval ({N}s remaining)"
     */
    private fun extractRustGateRemainingMs(e: Throwable): Long? {
        val msg = when (e) {
            is OrchestratorBridgeException.RecoveryFailed -> e.errorMessage
            else -> e.message ?: return null
        }
        if (!msg.contains("Rejoin suppressed")) return null
        val seconds = RUST_GATE_REMAINING_REGEX.find(msg)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: return null
        return seconds * 1000L
    }

    /**
     * Global rejoin interval check per spec §8.4.
     * 30-second minimum between ANY External Commit across all conversations.
     */
    private fun canAttemptRejoin(): Boolean =
        System.currentTimeMillis() - lastRejoinAttemptTime >= MIN_REJOIN_INTERVAL_MS

    // Matches the canonical FFI representation (lowercase hex, no separators).
    // See MLSPlatformLayer.toFfiView for the inverse.
    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }
}
