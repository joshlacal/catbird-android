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
        if (joinEpoch != other.joinEpoch) return false
        if (title != other.title) return false
        if (avatarURL != other.avatarURL) return false
        if (isActive != other.isActive) return false
        if (needsRejoin != other.needsRejoin) return false
        if (description != other.description) return false
        if (mutedUntil != other.mutedUntil) return false
        if (lastSyncedSeq != other.lastSyncedSeq) return false
        if (resetPending != other.resetPending) return false
        if (unrecoverableLocal != other.unrecoverableLocal) return false
        if (rejoinAttempts != other.rejoinAttempts) return false
        if (resetGeneration != other.resetGeneration) return false
        if (resetPendingTargetGroupId != other.resetPendingTargetGroupId) return false
        if (resetPendingGeneration != other.resetPendingGeneration) return false
        if (orchestratorState != other.orchestratorState) return false
        if (isQuarantined != other.isQuarantined) return false
        if (quarantineReasonTag != other.quarantineReasonTag) return false
        if (unreadCount != other.unreadCount) return false
        if (spaceUri != other.spaceUri) return false
        if (sequencerDid != other.sequencerDid) return false
        return true
    }

    override fun hashCode(): Int {
        var result = conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + groupId.contentHashCode()
        result = 31 * result + epoch.hashCode()
        result = 31 * result + joinEpoch.hashCode()
        result = 31 * result + (title?.hashCode() ?: 0)
        result = 31 * result + (avatarURL?.hashCode() ?: 0)
        result = 31 * result + isActive.hashCode()
        result = 31 * result + needsRejoin.hashCode()
        result = 31 * result + (description?.hashCode() ?: 0)
        result = 31 * result + (mutedUntil?.hashCode() ?: 0)
        result = 31 * result + lastSyncedSeq.hashCode()
        result = 31 * result + resetPending.hashCode()
        result = 31 * result + unrecoverableLocal.hashCode()
        result = 31 * result + rejoinAttempts
        result = 31 * result + resetGeneration
        result = 31 * result + (resetPendingTargetGroupId?.hashCode() ?: 0)
        result = 31 * result + (resetPendingGeneration ?: 0)
        result = 31 * result + (orchestratorState?.hashCode() ?: 0)
        result = 31 * result + isQuarantined.hashCode()
        result = 31 * result + (quarantineReasonTag?.hashCode() ?: 0)
        result = 31 * result + unreadCount
        result = 31 * result + (spaceUri?.hashCode() ?: 0)
        result = 31 * result + (sequencerDid?.hashCode() ?: 0)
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
