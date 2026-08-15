package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persisted RecoveryTracker rejoin-backoff snapshot for one conversation
 * (WS-5.4, invariant E7). Written through from the Rust orchestrator via
 * `OrchestratorStorageCallback.setRecoveryBackoff` on every failed rejoin
 * attempt; read back in bulk by `getRecoveryState` for startup hydration so
 * an app restart cannot reset rejoin backoff.
 *
 * Mirrors the Rust `PersistedRecoveryBackoff` / FFI
 * `FfiPersistedRecoveryBackoff` shape (and the iOS WS-6.4 twin). All
 * timestamps are Unix epoch milliseconds.
 */
@Entity(tableName = "recovery_backoff")
data class RecoveryBackoffEntity(
    @PrimaryKey val conversationId: String,
    /** Consecutive failed rejoin attempts. */
    val failedRejoinCount: Int,
    /** When the most recent rejoin attempt happened (epoch ms). */
    val lastAttemptAtMs: Long,
    /**
     * When the maxed-out rejoin lockout expires (epoch ms). Null when the
     * conversation has not exhausted MAX_REJOIN_ATTEMPTS.
     */
    val quarantinedUntilMs: Long? = null,
)
