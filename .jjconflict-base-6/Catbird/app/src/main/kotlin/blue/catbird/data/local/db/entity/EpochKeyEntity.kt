package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import androidx.room.ForeignKey
import java.util.Date

/**
 * Room entity for MLS epoch key storage
 *
 * Kotlin equivalent of iOS MLSEpochKeyModel
 * Stores epoch secret material for message decryption across epochs
 */
@Entity(
    tableName = "epoch_keys",
    indices = [
        Index(value = ["conversationID"]),
        Index(value = ["currentUserDID"]),
        Index(value = ["epoch"]),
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
data class EpochKeyEntity(
    @PrimaryKey
    val epochKeyID: String,

    val conversationID: String,

    val currentUserDID: String,

    val epoch: Long,

    val keyMaterial: ByteArray,

    val createdAt: Date,

    val expiresAt: Date? = null,

    val isActive: Boolean = true
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as EpochKeyEntity

        if (epochKeyID != other.epochKeyID) return false
        if (conversationID != other.conversationID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (epoch != other.epoch) return false
        if (!keyMaterial.contentEquals(other.keyMaterial)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = epochKeyID.hashCode()
        result = 31 * result + conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + epoch.hashCode()
        result = 31 * result + keyMaterial.contentHashCode()
        return result
    }

    /**
     * Check if epoch key is expired
     */
    val isExpired: Boolean
        get() = expiresAt?.let { Date().after(it) } ?: false

    /**
     * Age of epoch key in seconds
     */
    val ageInSeconds: Long
        get() = (Date().time - createdAt.time) / 1000

    /**
     * Age of epoch key in days
     */
    val ageInDays: Int
        get() = (ageInSeconds / 86400).toInt()
}
