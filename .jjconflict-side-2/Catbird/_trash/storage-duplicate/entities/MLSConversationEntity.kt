package blue.catbird.storage.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import androidx.room.Index

@Entity(
    tableName = "mls_conversations",
    indices = [
        Index(value = ["currentUserDID"]),
        Index(value = ["consecutiveFailures", "lastRecoveryAttempt"], name = "idx_conversation_recovery")
    ]
)
data class MLSConversationEntity(
    @PrimaryKey
    @ColumnInfo(name = "conversationID")
    val conversationId: String,

    @ColumnInfo(name = "currentUserDID")
    val currentUserDid: String,

    @ColumnInfo(name = "groupID", typeAffinity = ColumnInfo.BLOB)
    val groupId: ByteArray,

    @ColumnInfo(name = "epoch", defaultValue = "0")
    val epoch: Long,

    @ColumnInfo(name = "joinMethod", defaultValue = "'unknown'")
    val joinMethod: String,

    @ColumnInfo(name = "joinEpoch", defaultValue = "0")
    val joinEpoch: Long,

    @ColumnInfo(name = "title")
    val title: String?,

    @ColumnInfo(name = "avatarURL")
    val avatarUrl: String?,

    @ColumnInfo(name = "createdAt")
    val createdAt: Long,

    @ColumnInfo(name = "updatedAt")
    val updatedAt: Long,

    @ColumnInfo(name = "lastMessageAt")
    val lastMessageAt: Long?,

    @ColumnInfo(name = "isActive", defaultValue = "1")
    val isActive: Boolean,

    @ColumnInfo(name = "needsRejoin", defaultValue = "0")
    val needsRejoin: Boolean,

    @ColumnInfo(name = "rejoinRequestedAt")
    val rejoinRequestedAt: Long?,

    // Recovery tracking (from v5 migration)
    @ColumnInfo(name = "lastRecoveryAttempt")
    val lastRecoveryAttempt: Long?,

    @ColumnInfo(name = "consecutiveFailures", defaultValue = "0")
    val consecutiveFailures: Int,

    // Membership tracking (from v6 migration)
    @ColumnInfo(name = "lastMembershipChangeAt")
    val lastMembershipChangeAt: Long?,

    @ColumnInfo(name = "unacknowledgedMemberChanges", defaultValue = "0")
    val unacknowledgedMemberChanges: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as MLSConversationEntity

        if (conversationId != other.conversationId) return false
        if (!groupId.contentEquals(other.groupId)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = conversationId.hashCode()
        result = 31 * result + groupId.contentHashCode()
        return result
    }
}
