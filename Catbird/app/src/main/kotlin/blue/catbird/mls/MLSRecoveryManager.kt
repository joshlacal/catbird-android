package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import kotlinx.coroutines.delay
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §8: Recovery State Machine.
 *
 * States: HEALTHY, NEEDS_REJOIN, UNRECOVERABLE_LOCAL, RESET_PENDING
 * (persisted to Room via ConversationEntity flags)
 *
 * External Commits ONLY happen here (deferred recovery) or in missing-group
 * inline recovery. NEVER in send path.
 */
@Singleton
class MLSRecoveryManager @Inject constructor(
    private val mlsClient: MLSClient,
    private val conversationDao: ConversationDao,
    private val sessionManager: SessionManager,
) {
    companion object {
        const val MAX_REJOIN_ATTEMPTS = 3
        const val MIN_REJOIN_INTERVAL_MS = 30_000L // Global, across ALL conversations
        val REJOIN_BACKOFF_MS = longArrayOf(30_000, 120_000, 600_000) // 30s, 2m, 10m
        const val DEFERRED_PAUSE_MS = 200L // Between conversations

        /**
         * Fallback retry-after window when the server returns 429 without a
         * parseable "Retry after N seconds" body. Matches the Rust orchestrator's
         * global rejoin-interval floor so we don't out-pace its RecoveryTracker.
         */
        private const val DEFAULT_RETRY_AFTER_MS = 30_000L

        // Matches mls-ds commit_group_change.rs:797 ("Retry after {N} seconds.").
        private val RETRY_AFTER_REGEX = Regex("""Retry after (\d+) second""")
    }

    private var lastRejoinAttemptTime = 0L

    /**
     * DEFERRED_RECOVERY per spec §8.5.
     * Called after each sync cycle by MLSSyncEngine.
     */
    suspend fun runDeferredRecovery() {
        if (!mlsClient.isInitialized) return
        val userDid = sessionManager.getSession()?.did ?: return
        val bridge = mlsClient.getClientBridge()
        val orchestrator = mlsClient.getOrchestrator()

        // Phase 1: Server-initiated resets (highest priority)
        val resetPending = conversationDao.getResetPendingConversations(userDid)
        for (conversation in resetPending) {
            if (!canAttemptRejoin()) {
                Timber.d("Global rejoin cooldown active, deferring reset recovery")
                break
            }
            try {
                // The reconciler writes the server's post-reset groupId into
                // Room before this loop runs (MLSPlatformLayer.upsertConversationFromServerInitial),
                // so ConversationEntity.groupId here is the new target group
                // the server minted. handleGroupReset adopts it on the Rust
                // side (mark_reset_pending → externalCommit under the hood)
                // and returns when local MLS state is aligned.
                val newGroupIdHex = conversation.groupId.toHex()
                Timber.i(
                    "Processing reset for ${conversation.conversationID} " +
                        "→ group ${newGroupIdHex.take(16)}… " +
                        "gen=${conversation.lastKnownResetGeneration}",
                )
                orchestrator.handleGroupReset(
                    conversation.conversationID,
                    newGroupIdHex,
                    conversation.lastKnownResetGeneration,
                )
                conversationDao.clearResetPendingAt(
                    conversationID = conversation.conversationID,
                    generation = conversation.lastKnownResetGeneration,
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
                if (retryAfterMs != null) {
                    Timber.w(
                        "Reset recovery rate-limited for ${conversation.conversationID} — " +
                            "server asked to wait ${retryAfterMs}ms. Leaving RESET_PENDING, " +
                            "will retry on the next sync cycle.",
                    )
                    // Project the global cooldown so we honor the server's
                    // Retry-After instead of only the 30s floor.
                    lastRejoinAttemptTime = System.currentTimeMillis() +
                        (retryAfterMs - MIN_REJOIN_INTERVAL_MS).coerceAtLeast(0L)
                } else {
                    Timber.e(e, "Reset recovery failed for ${conversation.conversationID}")
                    lastRejoinAttemptTime = System.currentTimeMillis()
                }
            }
            delay(DEFERRED_PAUSE_MS)
        }

        // Phase 2: Client-detected recovery
        val needsRejoin = conversationDao.getNeedsRejoinConversations(userDid)
        for (conversation in needsRejoin) {
            if (!canAttemptRejoin()) break
            if (conversation.rejoinAttempts >= MAX_REJOIN_ATTEMPTS) {
                conversationDao.setUnrecoverableLocal(conversation.conversationID, true)
                conversationDao.markNeedsRejoin(conversation.conversationID, false)
                Timber.w("${conversation.conversationID} is unrecoverable after $MAX_REJOIN_ATTEMPTS attempts")
                continue
            }

            // Check per-conversation backoff
            val backoffMs = REJOIN_BACKOFF_MS.getOrElse(conversation.rejoinAttempts) {
                REJOIN_BACKOFF_MS.last()
            }
            val rejoinRequestedAt = conversation.rejoinRequestedAt?.time ?: 0L
            if (System.currentTimeMillis() - rejoinRequestedAt < backoffMs) continue

            try {
                // TODO(#54): rejoinConversation was removed from the UniFFI
                // surface by #43. #54 will migrate NEEDS_REJOIN recovery onto
                // the new stage_commit/confirm_commit/discard flow. For now,
                // skip the auto-rejoin so the build compiles; the flag stays
                // set and the deferred loop will re-enter on the next sync
                // cycle when #54 has landed.
                Timber.w(
                    "Needs rejoin for ${conversation.conversationID} " +
                        "(attempt ${conversation.rejoinAttempts + 1}) — " +
                        "auto-rejoin stubbed pending #54.",
                )
                lastRejoinAttemptTime = System.currentTimeMillis()
            } catch (e: Exception) {
                val retryAfterMs = extractRetryAfterMs(e)
                if (retryAfterMs != null) {
                    // HTTP 429 — the Rust orchestrator's RecoveryTracker (or
                    // the server's per-convo rate limiter) rejected this
                    // attempt before it was even sent. Mirror the Rust-side
                    // semantics (recovery.rs:861): do NOT burn an attempt
                    // slot, since no External Commit was attempted. Project
                    // lastRejoinAttemptTime forward so the next sync tick
                    // honors the server's retry window instead of the 30s
                    // floor, and leave rejoinAttempts unchanged so MAX_ATTEMPTS
                    // cannot tip this conversation into UNRECOVERABLE_LOCAL
                    // from cooldowns alone.
                    Timber.w(
                        "Rejoin rate-limited for ${conversation.conversationID} " +
                            "(attempt ${conversation.rejoinAttempts + 1}/$MAX_REJOIN_ATTEMPTS) — " +
                            "server asked to wait ${retryAfterMs}ms. Not counting as a failed attempt.",
                    )
                    lastRejoinAttemptTime = System.currentTimeMillis() +
                        (retryAfterMs - MIN_REJOIN_INTERVAL_MS).coerceAtLeast(0L)
                } else {
                    conversationDao.setRejoinAttempts(
                        conversation.conversationID,
                        conversation.rejoinAttempts + 1,
                    )
                    lastRejoinAttemptTime = System.currentTimeMillis()
                    Timber.e(e, "Rejoin failed for ${conversation.conversationID}")
                }
            }
            delay(DEFERRED_PAUSE_MS)
        }
    }

    /**
     * Inspect an exception from `bridge.rejoinConversation` and, if it
     * represents an HTTP 429 from the gateway or the Rust RecoveryTracker's
     * cooldown path, return the requested retry-after interval in
     * milliseconds. Returns null for all other failure modes.
     *
     * Handles three shapes:
     *   - `OrchestratorBridgeException.ServerException(status=429, body=...)`
     *     — the typed 429 that surfaces from `force_rejoin_unlocked` when
     *     `commit_group_change` or another endpoint returned 429 with a
     *     "Retry after N seconds." body (mls-ds/.../commit_group_change.rs:797).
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
