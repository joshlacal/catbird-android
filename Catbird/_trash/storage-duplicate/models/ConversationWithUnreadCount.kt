package blue.catbird.storage.models

import androidx.room.Embedded
import androidx.room.Relation
import blue.catbird.storage.entities.MLSConversationEntity
import blue.catbird.storage.entities.MLSMessageEntity

/**
 * Represents a conversation with additional computed details like unread count.
 */
data class ConversationWithUnreadCount(
    @Embedded
    val conversation: MLSConversationEntity,
    
    val unreadCount: Int,
    
    @Relation(
        parentColumn = "conversationID",
        entityColumn = "conversationID"
    )
    val members: List<blue.catbird.storage.entities.MLSMemberEntity> = emptyList()
)
