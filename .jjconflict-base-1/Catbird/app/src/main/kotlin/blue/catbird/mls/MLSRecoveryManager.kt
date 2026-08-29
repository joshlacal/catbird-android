package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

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
    @ApplicationScope private val applicationScope: CoroutineScope,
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

        /**
         * Maximum number of active 429-triggered External Commit retries we
         * will schedule per conversation per process lifetime. Counter is
         * in-memory only and resets when MLS is re-initialized
         * (process restart, sign-out/sign-in). Cap exists to prevent epoch
         * spirals if every retry also gets rate-limited.
         */
        private const val EXTERNAL_COMMIT_RETRY_CAP = 2

        /**
         * Jitter window added to the server-provided `retryAfterSeconds` so
         * Android, iOS, and catmos clients don't all retry in lockstep.
         * Range: [0, 750ms). Tuned conservatively below the 1s padding we
         * already add (`retryAfterSeconds + 1s`).
         */
        private const val EXTERNAL_COMMIT_RETRY_JITTER_MS = 750L
    }

    private var lastRejoinAttemptTime = 0L

    /**
     * Per-conversation count of *currently-scheduled-or-attempted* External
     * Commit retries triggered by 429 responses. ConcurrentHashMap because
     * the value can be read on the sync-loop thread and written from
     * applicationScope.launch{} retries.
     *
     * Cleared per-key by the retry coroutine after a successful
     * `handleGroupReset`. Never persisted: an app restart should re-arm the
     * full retry budget along with the Rust RecoveryTracker.
     */
    private val externalCommitRetryCount = ConcurrentHashMap<String, Int>()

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
            val newGroupIdHex = conversation.resetPendingTargetGroupId
            val resetGeneration = conversation.resetPendingGeneration
            val targetGroup = newGroupIdHex?.let(ConversationIdentity::decodeCanonicalGroupID)
            val predecessorGroup = ConversationIdentity.canonicalizeStoredGroupID(
                conversation.groupId,
            )
            if (newGroupIdHex == null ||
                targetGroup == null ||
                resetGeneration == null ||
                resetGeneration < 0 ||
                conversation.resetGeneration != resetGeneration ||
                predecessorGroup == null ||
                predecessorGroup.contentEquals(targetGroup)
            ) {
                Timber.e(
                    "Refusing malformed reset authority for ${conversation.conversationID}: " +
                        "highWater=${conversation.resetGeneration}, " +
                        "pendingGeneration=$resetGeneration, hasTarget=${newGroupIdHex != null}",
                )
                continue
            }
            if (!canAttemptRejoin()) {
                Timber.d("Global rejoin cooldown active, deferring reset recovery")
                break
            }
            // The pending target and generation are the exact server
            // authority. They are validated before the cooldown so a malformed
            // row cannot block a later valid reset, and hoisted outside the
            // try/catch so a 429 retry reuses the same fenced values.
            try {
                // handleGroupReset is the deprecated FFI alias kept for backward
                // compat — it composes record_group_reset (which populates
                // Rust's in-memory ConversationState::ResetPending the
                // first-responder bootstrap reads from) and join_or_rejoin
                // (which now drives try_first_responder_bootstrap when both
                // Welcome and GroupInfo are absent post-reset). The deprecation
                // note is about event-handler inline ECommit; this is the
                // deferred-recovery loop, which is exactly where ECommit is
                // supposed to happen.
                Timber.i(
                        "Processing reset for ${conversation.conversationID} " +
                            "→ group ${newGroupIdHex.take(16)}… " +
                            "gen=$resetGeneration",
                )
                guardFfi("Orchestrator.handleGroupReset") {
                    orchestrator.handleGroupReset(
                        conversation.conversationID,
                        newGroupIdHex,
                        resetGeneration,
                    )
                }
                // Graft item 4: no Kotlin-side clear here. The Rust recovery
                // path synchronously calls the platform `completeResetPending`
                // callback, and that exact generation + target CAS is the sole
                // authority for projecting the group mapping, retiring the
                // reset tuple, and clearing the rejoin route. The unbound
                // clears that used to sit here raced it two ways: they were
                // not tenant-scoped, and they could erase a NEWER reset that
                // arrived while the FFI call was in flight — leaving the row
                // durably Active against a group it had never joined.
                // Successful join: clear any in-flight 429 retry budget for
                // this convo so a future rate-limit gets the full retry cap
                // again. Mirrors the Rust orchestrator clearing
                // failed_rejoins on success (recovery.rs:1269).
                externalCommitRetryCount.remove(conversation.conversationID)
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
                        // Parse the structured body (preferred over regex) so
                        // we can pull the exact `retryAfterSeconds` value the
                        // server asked for. Falls back to the regex result
                        // (already in ms via extractRetryAfterMs) when the
                        // body isn't JSON-shaped.
                        val serverError = e as? OrchestratorBridgeException.ServerException
                        val groupFrozen = serverError
                            ?.takeIf { it.status.toInt() == 423 }
                            ?.let { parseGroupFrozenException(it.body) }
                        val rateLimited = serverError
                            ?.takeIf { it.status.toInt() == 429 }
                            ?.let { parseRateLimitedException(it.body) }
                        val retryAfterSeconds = groupFrozen?.retryAfterSeconds
                            ?: rateLimited?.retryAfterSeconds
                            ?: (retryAfterMs / 1000L).toInt().coerceAtLeast(1)
                        val scope = rateLimited?.scope ?: if (groupFrozen != null) "group-frozen" else "convo"
                        Timber.w(
                            "Reset recovery paused for ${conversation.conversationID} — " +
                                "server asked to wait ${retryAfterSeconds}s scope=$scope. " +
                                "Leaving RESET_PENDING, scheduling targeted retry.",
                        )
                        // Project the global cooldown so we honor the server's
                        // Retry-After instead of only the 30s floor.
                        lastRejoinAttemptTime = System.currentTimeMillis() +
                            (retryAfterMs - MIN_REJOIN_INTERVAL_MS).coerceAtLeast(0L)
                        // Schedule a precise retry honoring the server's
                        // requested window — the 5s sync loop alone won't
                        // wake until after MIN_REJOIN_INTERVAL_MS (30s), but
                        // typical 429 retryAfterSeconds is 6s. Capped at
                        // EXTERNAL_COMMIT_RETRY_CAP per convo per session
                        // to prevent epoch spirals if every retry also 429s.
                        scheduleExternalCommitRetry(
                            convoId = conversation.conversationID,
                            newGroupIdHex = newGroupIdHex,
                            resetGeneration = resetGeneration,
                            retryAfterSeconds = retryAfterSeconds,
                        )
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
     *   - `OrchestratorBridgeException.ServerException(status=429/423, body=...)`
     *     — typed RateLimited or GroupFrozen responses from
     *     `commit_group_change`, preferably with a structured
     *     `retryAfterSeconds` body.
     *   - `OrchestratorBridgeException.Api(errorMessage="… status 429 …")` —
     *     429 wrapped as a generic API failure (older error path or a
     *     transport-layer rate-limit).
     *   - Any exception whose message string contains "429" — defensive
     *     fallback for error paths we don't yet recognize, so a future
     *     refactor in the Rust layer can't silently bring the stuck-state
     *     bug back.
     */
    private fun extractRetryAfterMs(e: Throwable): Long? {
        var statusCode: Int? = null
        val body = when (e) {
            is OrchestratorBridgeException.ServerException -> {
                statusCode = e.status.toInt()
                when (statusCode) {
                    429, 423 -> e.body
                    else -> return null
                }
            }
            is OrchestratorBridgeException.Api ->
                if (
                    e.errorMessage.contains("429") ||
                    e.errorMessage.contains("423") ||
                    e.errorMessage.contains("RateLimited") ||
                    e.errorMessage.contains("GroupFrozen")
                ) e.errorMessage else return null
            else -> {
                val msg = e.message ?: return null
                if (
                    !msg.contains("429") &&
                    !msg.contains("423") &&
                    !msg.contains("RateLimited") &&
                    !msg.contains("GroupFrozen")
                ) return null
                msg
            }
        }
        if (statusCode == 423 || body.contains("GroupFrozen")) {
            parseGroupFrozenException(body)?.let { return it.retryAfterSeconds * 1000L }
        }
        if (statusCode == 429 || body.contains("RateLimited")) {
            parseRateLimitedException(body)?.let { return it.retryAfterSeconds * 1000L }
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
     * Schedule a precise retry of the External Commit join flow after the
     * server's requested `retryAfterSeconds` window. Used when
     * `handleGroupReset` surfaced an HTTP 429 from `commitGroupChange` and
     * we want to retry faster than the next sync tick (5s) plus the
     * 30s global rejoin floor would allow.
     *
     * Safety properties:
     *   - **Bounded per convo per session**: each convo gets at most
     *     [EXTERNAL_COMMIT_RETRY_CAP] retries, tracked in
     *     `externalCommitRetryCount`. Hitting the cap drops the retry; the
     *     normal sync-loop deferred-recovery path remains as the safety net.
     *   - **No `force_rejoin` equivalent**: we call the same
     *     `orchestrator.handleGroupReset` the sync loop already uses. The
     *     Rust orchestrator's `is_rate_limited` check
     *     (`catbird-mls/src/orchestrator/recovery.rs:1272-1279`) does NOT
     *     burn a rejoin attempt slot on 429, so the retry can't drive a
     *     RecoveryTracker exhaustion that wasn't already going to happen.
     *   - **Jittered**: a uniform 0..[EXTERNAL_COMMIT_RETRY_JITTER_MS]
     *     random offset added to `retryAfterSeconds + 1s` prevents Android,
     *     iOS, and catmos clients from re-firing in lockstep.
     *   - **Fire-and-forget on the application scope**: the launch outlives
     *     the calling sync tick. The applicationScope's `SupervisorJob`
     *     ensures one retry failure doesn't propagate to the rest of the
     *     scope.
     */
    private fun scheduleExternalCommitRetry(
        convoId: String,
        newGroupIdHex: String,
        resetGeneration: Int,
        retryAfterSeconds: Int,
    ) {
        // Atomic check-and-increment so two concurrent 429s on the same
        // convo can't both pass the cap.
        val attempt = externalCommitRetryCount.merge(convoId, 1) { old, _ -> old + 1 } ?: 1
        if (attempt > EXTERNAL_COMMIT_RETRY_CAP) {
            Timber.w(
                "scheduleExternalCommitRetry($convoId): retry cap " +
                    "$EXTERNAL_COMMIT_RETRY_CAP reached (attempt=$attempt). " +
                    "Falling back to deferred-recovery sync-loop path.",
            )
            return
        }
        val jitter = Random.nextLong(EXTERNAL_COMMIT_RETRY_JITTER_MS)
        val delayMs = (retryAfterSeconds.toLong() + 1L) * 1000L + jitter
        Timber.i(
            "scheduleExternalCommitRetry($convoId): attempt $attempt/" +
                "$EXTERNAL_COMMIT_RETRY_CAP in ${delayMs}ms " +
                "(retryAfterSeconds=$retryAfterSeconds jitter=${jitter}ms)",
        )
        val schedulingDid = sessionManager.getSession()?.did
        applicationScope.launch {
            delay(delayMs)
            if (!mlsClient.isInitialized || sessionManager.getSession()?.did != schedulingDid) {
                Timber.d(
                    "scheduleExternalCommitRetry($convoId): MLS shut down or account switched " +
                        "before retry fired, dropping",
                )
                return@launch
            }
            val orchestrator = mlsClient.getOrchestrator()
            try {
                Timber.i(
                    "scheduleExternalCommitRetry($convoId): firing retry attempt " +
                        "$attempt/$EXTERNAL_COMMIT_RETRY_CAP → group " +
                        "${newGroupIdHex.take(16)}… gen=$resetGeneration",
                )
                guardFfi("Orchestrator.handleGroupReset") {
                    orchestrator.handleGroupReset(convoId, newGroupIdHex, resetGeneration)
                }
                // Success: clear the retry budget and let the next sync tick
                // observe the exact-CAS state the Rust `completeResetPending`
                // callback committed. Graft item 4 — same reasoning as the
                // success branch of runDeferredRecovery: the Kotlin clear that
                // used to sit here was a second, unbound authority.
                externalCommitRetryCount.remove(convoId)
                lastRejoinAttemptTime = System.currentTimeMillis()
                Timber.i(
                    "scheduleExternalCommitRetry($convoId): retry succeeded on attempt $attempt",
                )
            } catch (e: Exception) {
                // Retry failed. Don't recursively schedule from inside the
                // launch — that would let a stuck-429 chain bypass the cap
                // counter (already incremented). If we're still under the
                // cap and the failure is another 429, the next sync-loop
                // deferred-recovery tick will re-enter via the catch block
                // above and call scheduleExternalCommitRetry once more.
                val retryAfterMs = extractRetryAfterMs(e)
                Timber.w(
                    e,
                    "scheduleExternalCommitRetry($convoId): retry attempt " +
                        "$attempt failed (rateLimited=${retryAfterMs != null}). " +
                        "Sync-loop will pick this up.",
                )
            }
        }
    }

    /**
     * Global rejoin interval check per spec §8.4.
     * 30-second minimum between ANY External Commit across all conversations.
     */
    private fun canAttemptRejoin(): Boolean =
        System.currentTimeMillis() - lastRejoinAttemptTime >= MIN_REJOIN_INTERVAL_MS

    // Matches the canonical FFI representation (lowercase hex, no separators).
    // See MLSPlatformLayer.toFfiView for the inverse.
    private fun ByteArray.toHex(): String = MLSBlobCrypto.bytesToHex(this)
}
