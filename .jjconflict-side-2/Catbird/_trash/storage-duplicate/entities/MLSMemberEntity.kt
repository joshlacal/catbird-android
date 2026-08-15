package blue.catbird.storage.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "mls_members",
    foreignKeys = [
        ForeignKey(
            entity = MLSConversationEntity::class,
            parentColumns = ["conversationID"],
            childColumns = ["conversationID"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["conversationID", "did"], unique = true, name = "idx_member_convo_did"),
        Index(value = ["currentUserDID"], name = "idx_member_user")
    ]
)
data class MLSMemberEntity(
    @PrimaryKey
    @ColumnInfo(name = "memberID")
    val memberId: String,

    @ColumnInfo(name = "conversationID")
    val conversationId: String,

    @ColumnInfo(name = "currentUserDID")
    val currentUserDid: String,

    @ColumnInfo(name = "did")
    val did: String,

    @ColumnInfo(name = "handle")
    val handle: String?,

    @ColumnInfo(name = "displayName")
    val displayName: String?,

    @ColumnInfo(name = "avatar")
    val avatar: String?,

    @ColumnInfo(name = "leafIndex")
    val leafIndex: Long,

    @ColumnInfo(name = "credentialData", typeAffinity = ColumnInfo.BLOB)
    val credentialData: ByteArray?,

    @ColumnInfo(name = "signaturePublicKey", typeAffinity = ColumnInfo.BLOB)
    val signaturePublicKey: ByteArray?,

    @ColumnInfo(name = "addedAt")
    val addedAt: Long,

    @ColumnInfo(name = "updatedAt")
    val updatedAt: Long,

    @ColumnInfo(name = "removedAt")
    val removedAt: Long?,

    @ColumnInfo(name = "isActive", defaultValue = "1")
    val isActive: Boolean,

    @ColumnInfo(name = "role")
    val role: String,

    @ColumnInfo(name = "capabilities", typeAffinity = ColumnInfo.BLOB)
    val capabilities: ByteArray?,

    // v6 Membership history
    @ColumnInfo(name = "removedBy")
    val removedBy: String?,

    @ColumnInfo(name = "removalReason")
    val removalReason: String?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as MLSMemberEntity

        if (memberId != other.memberId) return false
        if (credentialData != null) {
            if (other.credentialData == null) return false
            if (!credentialData.contentEquals(other.credentialData)) return false
        } else if (other.credentialData != null) return false

        return true
    }

    override fun hashCode(): Int {
        var result = memberId.hashCode()
        result = 31 * result + (credentialData?.contentHashCode() ?: 0)
        return result
    }
}
