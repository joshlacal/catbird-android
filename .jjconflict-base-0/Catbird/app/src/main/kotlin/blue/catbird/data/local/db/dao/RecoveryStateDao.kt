package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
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

    @Upsert
    suspend fun upsertBackoff(entry: RecoveryBackoffEntity)

    @Query("SELECT * FROM recovery_backoff WHERE ownerUserDID = :ownerUserDID")
    suspend fun getAllBackoffs(ownerUserDID: String): List<RecoveryBackoffEntity>

    @Query(
        "SELECT * FROM recovery_backoff " +
            "WHERE ownerUserDID = :ownerUserDID AND conversationId = :conversationId",
    )
    suspend fun getBackoff(ownerUserDID: String, conversationId: String): RecoveryBackoffEntity?

    @Query(
        "DELETE FROM recovery_backoff " +
            "WHERE ownerUserDID = :ownerUserDID AND conversationId = :conversationId",
    )
    suspend fun clearBackoff(ownerUserDID: String, conversationId: String): Int

    // ── Global last-rejoin-attempt stamp ────────────────────────────────

    @Upsert
    suspend fun upsertGlobalState(state: RecoveryGlobalStateEntity)

    @Query(
        "SELECT lastGlobalRejoinAttemptAtMs FROM recovery_global_state " +
            "WHERE ownerUserDID = :ownerUserDID " +
            "AND id = ${RecoveryGlobalStateEntity.SINGLETON_ID}",
    )
    suspend fun getLastGlobalRejoinAttemptAtMs(ownerUserDID: String): Long?

    // ── Pending local deletes (WS-5.3 crash-safe force_delete_local) ────

    @Upsert
    suspend fun upsertPendingLocalDelete(intent: PendingLocalDeleteEntity)

    @Query(
        "DELETE FROM pending_local_deletes " +
            "WHERE ownerUserDID = :ownerUserDID AND conversationId = :conversationId",
    )
    suspend fun clearPendingLocalDelete(ownerUserDID: String, conversationId: String): Int

    @Query(
        "SELECT * FROM pending_local_deletes " +
            "WHERE ownerUserDID = :ownerUserDID AND conversationId = :conversationId",
    )
    suspend fun getPendingLocalDelete(
        ownerUserDID: String,
        conversationId: String,
    ): PendingLocalDeleteEntity?

    @Query("SELECT * FROM pending_local_deletes WHERE ownerUserDID = :ownerUserDID")
    suspend fun listPendingLocalDeletes(ownerUserDID: String): List<PendingLocalDeleteEntity>
}
