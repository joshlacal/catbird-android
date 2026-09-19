package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import java.util.UUID

/**
 * Append-only audit log of MLS membership changes for a conversation.
 *
 * Mirrors iOS [MLSMembershipEventModel](CatbirdMLSCore/.../Models/MLSMembershipEventModel.swift).
 * Local-only — there is no server endpoint for this; events are diff-derived
 * from the per-sync member list comparison in MLSPlatformLayer.
 *
 * `actorDID` is nullable because the server doesn't tell us who initiated a
 * commit; we can only infer the *effect* (who joined/left/changed role). When
 * the local user originated the action we can populate it from the call site.
 */
@Entity(
    tableName = "membership_events",
    indices = [
        Index(value = ["conversationID"]),
        Index(value = ["conversationID", "timestamp"]),
    ],
)
data class MembershipEventEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val conversationID: String,
    val currentUserDID: String,
    val memberDID: String,
    val eventType: String,
    val timestamp: Date,
    val actorDID: String? = null,
    val epoch: Long,
) {
    companion object {
        const val EVENT_JOINED = "joined"
        const val EVENT_LEFT = "left"
        const val EVENT_REMOVED = "removed"
        const val EVENT_PROMOTED = "promoted"
        const val EVENT_DEMOTED = "demoted"
    }
}
