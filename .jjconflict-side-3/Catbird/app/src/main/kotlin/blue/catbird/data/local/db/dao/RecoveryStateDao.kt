package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.PendingLocalDeleteEntity
import blue.catbird.data.local.db.entity.RecoveryBackoffEntity
import blue.catbird.data.local.db.entity.RecoveryGlobalStateEntity

/**
 * DAO backing the WS-5.4 (invariant E7) RecoveryTracker persistence and the
 * WS-5.3 pending-local-delete intents surfaced through
 * `OrchestratorStorageCallback` (see MLSPlatformLayer). All writes are
 * durable Room/SQLCipher writes — they must survive process restart so the
 * Rust orchestrator's startup hydration sees exactly what was written.
 */
@Dao
interface RecoveryStateDao {

    // ── Per-conversation rejoin backoff (E7) ────────────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBackoff(entry: RecoveryBackoffEntity)

    @Query("SELECT * FROM recovery_backoff")
    suspend fun getAllBackoffs(): List<RecoveryBackoffEntity>

    @Query("SELECT * FROM recovery_backoff WHERE conversationId = :conversationId")
    suspend fun getBackoff(conversationId: String): RecoveryBackoffEntity?

    @Query("DELETE FROM recovery_backoff WHERE conversationId = :conversationId")
    suspend fun clearBackoff(conversationId: String)

    // ── Global last-rejoin-attempt stamp ────────────────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGlobalState(state: RecoveryGlobalStateEntity)

    @Query(
        "SELECT lastGlobalRejoinAttemptAtMs FROM recovery_global_state " +
            "WHERE id = ${RecoveryGlobalStateEntity.SINGLETON_ID}"
    )
    suspend fun getLastGlobalRejoinAttemptAtMs(): Long?

    // ── Pending local deletes (WS-5.3 crash-safe force_delete_local) ────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingLocalDelete(intent: PendingLocalDeleteEntity)

    @Query("DELETE FROM pending_local_deletes WHERE conversationId = :conversationId")
    suspend fun clearPendingLocalDelete(conversationId: String)

    @Query("SELECT * FROM pending_local_deletes")
    suspend fun listPendingLocalDeletes(): List<PendingLocalDeleteEntity>
}
