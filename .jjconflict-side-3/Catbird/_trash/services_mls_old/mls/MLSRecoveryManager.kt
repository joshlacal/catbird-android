package blue.catbird.services.mls

import android.util.Log
import blue.catbird.data.local.db.MLSDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages MLS desynchronization detection and automatic recovery.
 *
 * Follows the iOS pattern: recovery is silent and automatic.
 * After persistent decryption failures (3+ on the same message, or
 * accumulated failures), the sync engine auto-triggers an External Commit
 * rejoin without user intervention.
 *
 * Responsibilities:
 * - Track per-conversation decryption failure counts
 * - Decide when automatic recovery should be triggered
 * - Deduplicate concurrent recovery attempts
 * - Rate-limit recovery with exponential backoff
 */
@Singleton
class MLSRecoveryManager @Inject constructor() {
    companion object {
        private const val TAG = "MLSRecoveryManager"
        private const val MAX_AUTO_RECOVER_ATTEMPTS = 3
        private const val PERSISTENT_FAILURE_THRESHOLD = 3
        private const val EPOCH_DIVERGENCE_THRESHOLD = 5

        /** Spec-required global minimum interval between ANY rejoin attempt (all conversations). */
        private const val MIN_REJOIN_INTERVAL_MS = 30_000L
    }

    // Per-conversation recovery tracking
    data class RecoveryTracking(
        val failedAttempts: Int = 0,
        val lastAttemptTimestamp: Long = 0L,
        val isRecovering: Boolean = false
    )

    // Per-message decryption failure counts (convoId -> (messageId -> count))
    private val decryptionFailures = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    // Per-conversation consecutive commit failure counts (convoId -> count)
    private val commitFailureCounts = ConcurrentHashMap<String, Int>()

    // Per-conversation recovery tracking
    private val recoveryTracking = ConcurrentHashMap<String, RecoveryTracking>()

    // In-flight recovery deduplication (like iOS inFlightExternalCommits)
    private val inFlightRecoveries = ConcurrentHashMap<String, Boolean>()
    private val stateMutex = Mutex()

    // Global rejoin throttle: timestamp of the last rejoin attempt across ALL conversations
    @Volatile
    private var lastGlobalRejoinAt: Long = 0L

    // MARK: - Failure Tracking

    /**
     * Record a decryption failure for a message.
     * Returns true if this conversation should auto-recover (threshold exceeded).
     */
    suspend fun recordDecryptionFailure(convoId: String, messageId: String): Boolean {
        val convoFailures = decryptionFailures.getOrPut(convoId) { ConcurrentHashMap() }
        val count = convoFailures.merge(messageId, 1) { old, new -> old + new } ?: 1
        Log.w(TAG, "Decryption failure #$count for message $messageId in $convoId")

        if (count >= PERSISTENT_FAILURE_THRESHOLD) {
            Log.e(TAG, "Persistent failure threshold reached for $convoId (message $messageId failed $count times)")
            return true
        }

        // Also check total failures across all messages in this conversation
        val totalFailures = convoFailures.values.sum()
        if (totalFailures >= PERSISTENT_FAILURE_THRESHOLD) {
            Log.e(TAG, "Total failure threshold reached for $convoId ($totalFailures total failures)")
            return true
        }

        return false
    }

    /**
     * Clear failure tracking for a conversation (after successful recovery or message decrypt).
     */
    fun clearFailures(convoId: String) {
        decryptionFailures.remove(convoId)
    }

    // MARK: - Commit Failure Tracking

    /**
     * Record a consecutive commit processing failure (e.g. WrongEpoch / EpochMismatch).
     * Returns true if the epoch divergence threshold has been reached and the
     * conversation should be flagged for rejoin.
     */
    fun recordCommitFailure(conversationId: String): Boolean {
        val count = commitFailureCounts.merge(conversationId, 1) { old, _ -> old + 1 } ?: 1
        Log.w(TAG, "Commit failure #$count for $conversationId (threshold=$EPOCH_DIVERGENCE_THRESHOLD)")
        return count >= EPOCH_DIVERGENCE_THRESHOLD
    }

    /**
     * Clear consecutive commit failure count (after a successful commit process).
     */
    fun clearCommitFailures(conversationId: String) {
        commitFailureCounts.remove(conversationId)
    }

    // MARK: - Recovery Gating

    /**
     * Check if auto-recovery should proceed for this conversation.
     * Enforces rate limiting and max attempts.
     */
    suspend fun shouldAutoRecover(convoId: String): Boolean = stateMutex.withLock {
        // Global throttle: spec requires 30s minimum between ANY rejoin across ALL conversations
        val timeSinceLastGlobalRejoin = System.currentTimeMillis() - lastGlobalRejoinAt
        if (timeSinceLastGlobalRejoin < MIN_REJOIN_INTERVAL_MS) {
            val remaining = MIN_REJOIN_INTERVAL_MS - timeSinceLastGlobalRejoin
            Log.d(TAG, "Global rejoin cooldown active (${remaining}ms remaining) — skipping $convoId")
            return false
        }

        val tracking = recoveryTracking[convoId] ?: RecoveryTracking()

        if (tracking.isRecovering) {
            Log.d(TAG, "Recovery already in-flight for $convoId")
            return false
        }

        if (tracking.failedAttempts >= MAX_AUTO_RECOVER_ATTEMPTS) {
            Log.e(TAG, "Max auto-recovery attempts ($MAX_AUTO_RECOVER_ATTEMPTS) reached for $convoId")
            return false
        }

        if (isOnCooldown(tracking)) {
            val remaining = cooldownRemaining(tracking)
            Log.d(TAG, "Recovery on cooldown for $convoId (${remaining}ms remaining)")
            return false
        }

        return true
    }

    /**
     * Mark recovery as started (in-flight).
     * Returns false if already in-flight (deduplication).
     */
    suspend fun markRecoveryStarted(convoId: String): Boolean = stateMutex.withLock {
        if (inFlightRecoveries.putIfAbsent(convoId, true) != null) {
            Log.d(TAG, "Deduplicated concurrent recovery for $convoId")
            return false
        }

        val tracking = recoveryTracking[convoId] ?: RecoveryTracking()
        recoveryTracking[convoId] = tracking.copy(isRecovering = true)
        lastGlobalRejoinAt = System.currentTimeMillis()
        Log.i(TAG, "Auto-recovery started for $convoId (attempt ${tracking.failedAttempts + 1})")
        return true
    }

    /**
     * Mark recovery as succeeded. Clears all tracking.
     */
    suspend fun markRecoverySucceeded(convoId: String) = stateMutex.withLock {
        Log.i(TAG, "Auto-recovery succeeded for $convoId")
        recoveryTracking.remove(convoId)
        decryptionFailures.remove(convoId)
        inFlightRecoveries.remove(convoId)
    }

    /**
     * Mark recovery as failed. Increments attempt counter for backoff.
     * When max attempts reached, persists UNRECOVERABLE_LOCAL state (spec §8.1).
     */
    suspend fun markRecoveryFailed(
        convoId: String,
        error: Exception,
        database: MLSDatabase? = null,
        apiClient: MLSAPIClient? = null
    ) = stateMutex.withLock {
        val tracking = recoveryTracking[convoId] ?: RecoveryTracking()
        val newAttempts = tracking.failedAttempts + 1
        Log.e(TAG, "Auto-recovery failed for $convoId (attempt $newAttempts/$MAX_AUTO_RECOVER_ATTEMPTS): ${error.message}")

        if (newAttempts >= MAX_AUTO_RECOVER_ATTEMPTS) {
            Log.e(TAG, "Max recovery attempts reached for $convoId -- marking UNRECOVERABLE_LOCAL")
            database?.conversationDao()?.setUnrecoverableLocal(convoId, true)
            database?.conversationDao()?.markNeedsRejoin(convoId, false)
            // Report to server (spec §8.6) — fire and forget
            apiClient?.let { client ->
                CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                    client.reportRecoveryFailure(convoId)
                }
            }
        }

        val now = System.currentTimeMillis()
        lastGlobalRejoinAt = now
        recoveryTracking[convoId] = RecoveryTracking(
            failedAttempts = newAttempts,
            lastAttemptTimestamp = now,
            isRecovering = false
        )
        inFlightRecoveries.remove(convoId)
    }

    /**
     * Mark a conversation as healthy after successful message processing.
     */
    fun markHealthy(convoId: String) {
        val hadTracking = recoveryTracking.remove(convoId) != null
        val hadFailures = decryptionFailures.remove(convoId) != null
        val hadCommitFailures = commitFailureCounts.remove(convoId) != null
        if (hadTracking || hadFailures || hadCommitFailures) {
            Log.i(TAG, "Marked $convoId as healthy (cleared recovery state)")
        }
    }

    /**
     * Check if a recovery is currently in-flight for a conversation.
     */
    fun isRecovering(convoId: String): Boolean {
        return inFlightRecoveries.containsKey(convoId)
    }

    // MARK: - Backoff

    private fun isOnCooldown(tracking: RecoveryTracking): Boolean {
        if (tracking.failedAttempts == 0) return false
        val cooldownMs = cooldownForAttempts(tracking.failedAttempts)
        val elapsed = System.currentTimeMillis() - tracking.lastAttemptTimestamp
        return elapsed < cooldownMs
    }

    private fun cooldownRemaining(tracking: RecoveryTracking): Long {
        val cooldownMs = cooldownForAttempts(tracking.failedAttempts)
        val elapsed = System.currentTimeMillis() - tracking.lastAttemptTimestamp
        return (cooldownMs - elapsed).coerceAtLeast(0)
    }

    internal fun cooldownForAttempts(attempts: Int): Long = when (attempts) {
        0 -> 0L
        1 -> 30_000L      // 30 seconds
        2 -> 120_000L     // 2 minutes
        3 -> 600_000L     // 10 minutes
        else -> 3_600_000L // 1 hour
    }
}
