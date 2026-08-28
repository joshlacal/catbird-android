package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/**
 * Durable identity edge from a retired local projection key to the stable
 * server conversation UUID.
 *
 * [aliasID] is an exact, opaque storage key. It is never decoded as a UUID or
 * accepted as server authority. [groupId] is the canonical MLS byte identity
 * that fences adoption, while [incarnationEpoch] and [resetGeneration] prevent
 * a delayed cleanup from retiring a newer projection that reused the same
 * textual key.
 */
@Entity(
    tableName = "conversation_aliases",
    primaryKeys = ["ownerUserDID", "aliasKind", "aliasID"],
    indices = [
        Index(value = ["canonicalConversationID"]),
        Index(value = ["canonicalConversationID", "ownerUserDID"]),
        Index(value = ["ownerUserDID", "canonicalConversationID"]),
        Index(value = ["ownerUserDID", "groupId"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["conversationID", "currentUserDID"],
            childColumns = ["canonicalConversationID", "ownerUserDID"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ConversationAliasEntity(
    val ownerUserDID: String,
    val aliasKind: String,
    val aliasID: String,
    val canonicalConversationID: String,
    val groupId: ByteArray,
    val incarnationEpoch: Long,
    val resetGeneration: Int,
    val retiredAt: Long? = null,
) {
    init {
        require(aliasKind in ALIAS_KINDS) { "Unknown conversation alias kind" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ConversationAliasEntity) return false
        return ownerUserDID == other.ownerUserDID &&
            aliasKind == other.aliasKind &&
            aliasID == other.aliasID &&
            canonicalConversationID == other.canonicalConversationID &&
            groupId.contentEquals(other.groupId) &&
            incarnationEpoch == other.incarnationEpoch &&
            resetGeneration == other.resetGeneration &&
            retiredAt == other.retiredAt
    }

    override fun hashCode(): Int {
        var result = ownerUserDID.hashCode()
        result = 31 * result + aliasKind.hashCode()
        result = 31 * result + aliasID.hashCode()
        result = 31 * result + canonicalConversationID.hashCode()
        result = 31 * result + groupId.contentHashCode()
        result = 31 * result + incarnationEpoch.hashCode()
        result = 31 * result + resetGeneration
        result = 31 * result + (retiredAt?.hashCode() ?: 0)
        return result
    }

    companion object {
        const val KIND_RAW = "raw"
        const val KIND_HISTORICAL = "historical"
        private val ALIAS_KINDS = setOf(KIND_RAW, KIND_HISTORICAL)
    }
}
