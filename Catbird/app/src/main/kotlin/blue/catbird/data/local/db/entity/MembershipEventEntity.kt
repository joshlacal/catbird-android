package blue.catbird.data.local.db.entity

import java.util.Date
import java.util.UUID

/**
 * In-memory UI view-model projection for MLS membership audit events (Room MLS tables are retired).
 */
data class MembershipEventEntity(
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
