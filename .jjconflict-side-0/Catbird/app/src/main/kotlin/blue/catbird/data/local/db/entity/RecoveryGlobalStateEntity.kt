package blue.catbird.data.local.db.entity

import androidx.room.Entity

/**
 * One logical singleton per authenticated owner holding global
 * (non-per-conversation) RecoveryTracker state. The owner is part of the key
 * because dependency injection can open the MLS database before login and
 * retain that same encrypted file across account changes.
 *
 * `lastGlobalRejoinAttemptAtMs` backs the orchestrator's
 * MIN_REJOIN_INTERVAL across restarts (WS-5.4): the last rejoin attempt on
 * ANY conversation, in Unix epoch milliseconds.
 */
@Entity(
    tableName = "recovery_global_state",
    primaryKeys = ["ownerUserDID", "id"],
)
data class RecoveryGlobalStateEntity(
    /** Authenticated account that owns this logical singleton. */
    val ownerUserDID: String,
    /** Always [SINGLETON_ID]; the table holds exactly one row. */
    val id: Int = SINGLETON_ID,
    val lastGlobalRejoinAttemptAtMs: Long? = null,
) {
    companion object {
        const val SINGLETON_ID = 0
    }
}
