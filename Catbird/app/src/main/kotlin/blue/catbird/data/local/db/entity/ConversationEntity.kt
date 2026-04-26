package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import java.util.Date

/**
 * Room entity for MLS conversation storage
 *
 * Kotlin equivalent of iOS MLSConversationModel
 * Maps to database table for storing conversation metadata and state
 */
@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["currentUserDID"]),
        Index(value = ["groupId"], unique = true),
        Index(value = ["lastMessageAt"])
    ]
)
data class ConversationEntity(
    @PrimaryKey
    val conversationID: String,

    val currentUserDID: String,

    val groupId: ByteArray,

    val epoch: Long,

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

    val lastKnownResetGeneration: Int = 0,

    val pendingNewGroupId: String? = null,

    val pendingResetGeneration: Int? = null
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
}
