package blue.catbird.data.local.db.entity

import blue.catbird.mls.ConversationRow
import blue.catbird.mls.GroupMetadataRow
import java.util.Date

/**
 * In-memory UI view-model projection for an MLS conversation row returned by
 * `CatbirdMlsClient` (Room MLS tables are retired).
 */
data class ConversationEntity(
    val conversationID: String,
    val currentUserDID: String,
    val groupId: ByteArray,
    val epoch: Long,
    val joinEpoch: Long = 0L,
    val title: String? = null,
    val avatarURL: String? = null,
    val createdAt: Date,
    val updatedAt: Date,
    val lastMessageAt: Date? = null,
    val isActive: Boolean = true,
    val needsRejoin: Boolean = false,
    val rejoinRequestedAt: Date? = null,
    val description: String? = null,
    val mutedUntil: Long? = null,
    val lastSyncedSeq: Long = 0L,
    val resetPending: Boolean = false,
    val unrecoverableLocal: Boolean = false,
    val rejoinAttempts: Int = 0,
    val resetGeneration: Int = 0,
    val resetPendingTargetGroupId: String? = null,
    val resetPendingGeneration: Int? = null,
    val pendingResetNotifiedAtMs: Long? = null,
    val orchestratorState: String? = null,
    val isQuarantined: Boolean = false,
    val quarantineReasonTag: String? = null,
    val quarantineSinceMs: Long? = null,
    val quarantineSuspectedDids: String? = null,
    val unreadCount: Int = 0,
    val spaceUri: String? = null,
    val sequencerDid: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ConversationEntity
        if (conversationID != other.conversationID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (!groupId.contentEquals(other.groupId)) return false
        if (epoch != other.epoch) return false
        return true
    }

    override fun hashCode(): Int {
        var result = conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + groupId.contentHashCode()
        result = 31 * result + epoch.hashCode()
        return result
    }

    companion object {
        fun fromSdkRow(
            row: ConversationRow,
            currentUserDid: String,
            metadata: GroupMetadataRow? = null,
        ): ConversationEntity {
            val updated = Date(row.updatedAtMs)
            return ConversationEntity(
                conversationID = row.conversationId,
                currentUserDID = currentUserDid,
                groupId = row.groupId,
                epoch = row.epoch,
                title = metadata?.title ?: row.title,
                description = metadata?.description,
                createdAt = updated,
                updatedAt = updated,
                lastMessageAt = updated,
                lastSyncedSeq = row.lastSeq,
                resetGeneration = row.generation.toInt(),
                unreadCount = row.unreadCount.toInt(),
                spaceUri = row.spaceUri,
                sequencerDid = row.sequencerDid,
            )
        }
    }
}
