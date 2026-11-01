package blue.catbird.data.local.db.entity

import java.util.Date

/**
 * In-memory UI view-model projection for MLS message reactions (Room MLS tables are retired).
 */
data class ReactionEntity(
    val id: Long = 0,
    val messageId: String,
    val conversationId: String,
    val senderDid: String,
    val emoji: String,
    val action: String,
    val createdAt: Date,
)
