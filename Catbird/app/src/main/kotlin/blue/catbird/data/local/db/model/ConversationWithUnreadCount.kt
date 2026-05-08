package blue.catbird.data.local.db.model

import androidx.room.Embedded
import androidx.room.Relation
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MessageEntity

data class ConversationWithUnreadCount(
    @Embedded
    val conversation: ConversationEntity,
    
    val unreadCount: Int,

    val lastMessagePreview: String? = null,

    @Relation(
        parentColumn = "conversationID",
        entityColumn = "conversationID"
    )
    val members: List<MemberEntity> = emptyList()
)
