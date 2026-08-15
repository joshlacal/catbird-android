package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import androidx.room.ForeignKey
import java.util.Date

/**
 * Room entity for MLS group member storage
 *
 * Kotlin equivalent of iOS MLSMemberModel
 * Tracks group membership and member metadata
 */
@Entity(
    tableName = "members",
    indices = [
        Index(value = ["conversationID"]),
        Index(value = ["currentUserDID"]),
        Index(value = ["did"]),
        Index(value = ["isActive"])
    ],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["conversationID"],
            childColumns = ["conversationID"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class MemberEntity(
    @PrimaryKey
    val memberID: String,

    val conversationID: String,

    val currentUserDID: String,

    val did: String,

    val handle: String? = null,

    val displayName: String? = null,

    val avatar: String? = null,

    val leafIndex: Int,

    val credentialData: ByteArray? = null,

    val signaturePublicKey: ByteArray? = null,

    val addedAt: Date,

    val updatedAt: Date,

    val removedAt: Date? = null,

    val isActive: Boolean = true,

    val role: String = "member",

    val capabilitiesJSON: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as MemberEntity

        if (memberID != other.memberID) return false
        if (conversationID != other.conversationID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (did != other.did) return false

        return true
    }

    override fun hashCode(): Int {
        var result = memberID.hashCode()
        result = 31 * result + conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + did.hashCode()
        return result
    }

    companion object {
        const val ROLE_MEMBER = "member"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MODERATOR = "moderator"
    }
}
