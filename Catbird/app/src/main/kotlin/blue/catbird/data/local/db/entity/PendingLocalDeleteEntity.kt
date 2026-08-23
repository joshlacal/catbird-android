package blue.catbird.data.local.db.entity

import androidx.room.Entity

/**
 * Persisted intent row for an in-progress `force_delete_local`
 * (WS-5.3 crash safety). Written BEFORE the MLS-layer and storage deletes
 * run; cleared after every delete step succeeded. Rows that survive a
 * restart mark deletes that crashed mid-flight and are consumed by the
 * orchestrator's startup reconcile sweep via
 * `OrchestratorStorageCallback.listPendingLocalDeletes`.
 *
 * Mirrors the Rust `PendingLocalDelete` / FFI `FfiPendingLocalDelete` shape.
 */
@Entity(
    tableName = "pending_local_deletes",
    primaryKeys = ["ownerUserDID", "conversationId"],
)
data class PendingLocalDeleteEntity(
    /** Authenticated account that owns this delete intent. */
    val ownerUserDID: String,
    val conversationId: String,
    /** Hex group id bound to the conversation when the delete started. */
    val groupIdHex: String? = null,
    /** When the delete intent was recorded (epoch ms); diagnostics only. */
    val markedAtMs: Long = System.currentTimeMillis(),
)
