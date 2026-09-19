package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date

@Entity(
    tableName = "reactions",
    indices = [
        Index(value = ["messageId"]),
        Index(value = ["conversationId"]),
        Index(value = ["messageId", "senderDid", "emoji"], unique = true)
    ]
)
data class ReactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val messageId: String,

    val conversationId: String,

    val senderDid: String,

    val emoji: String,

    val action: String,

    val createdAt: Date
)
