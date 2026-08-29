package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pending_messages")
data class PendingMessageEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    val plaintextHash: String,
    val createdAt: Long = System.currentTimeMillis(),
)
