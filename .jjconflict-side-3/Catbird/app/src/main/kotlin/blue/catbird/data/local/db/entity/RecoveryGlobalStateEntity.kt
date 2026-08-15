package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Single-row table holding global (non-per-conversation) RecoveryTracker
 * state for the current user (the MLS database is already per-user).
 *
 * `lastGlobalRejoinAttemptAtMs` backs the orchestrator's
 * MIN_REJOIN_INTERVAL across restarts (WS-5.4): the last rejoin attempt on
 * ANY conversation, in Unix epoch milliseconds.
 */
@Entity(tableName = "recovery_global_state")
data class RecoveryGlobalStateEntity(
    /** Always [SINGLETON_ID]; the table holds exactly one row. */
    @PrimaryKey val id: Int = SINGLETON_ID,
    val lastGlobalRejoinAttemptAtMs: Long? = null,
) {
    companion object {
        const val SINGLETON_ID = 0
    }
}
