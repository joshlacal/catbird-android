package blue.catbird.domain.model

import blue.catbird.data.local.db.entity.ConversationEntity

/**
 * Extension functions for mapping between ConversationEntity and Conversation domain model
 */

/**
 * Convert ConversationEntity to domain Conversation model
 */
fun ConversationEntity.toDomain(
    members: List<Member> = emptyList(),
    unreadCount: Int = 0
): Conversation {
    return Conversation(
        conversationID = conversationID,
        currentUserDID = currentUserDID,
        groupId = groupId,
        epoch = epoch,
        title = title,
        avatarURL = avatarURL,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastMessageAt = lastMessageAt,
        isActive = isActive,
        needsRejoin = needsRejoin,
        rejoinRequestedAt = rejoinRequestedAt,
        members = members,
        unreadCount = unreadCount
    )
}

/**
 * Convert domain Conversation model to ConversationEntity
 */
fun Conversation.toEntity(): ConversationEntity {
    return ConversationEntity(
        conversationID = conversationID,
        currentUserDID = currentUserDID,
        groupId = groupId,
        epoch = epoch,
        title = title,
        avatarURL = avatarURL,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastMessageAt = lastMessageAt,
        isActive = isActive,
        needsRejoin = needsRejoin,
        rejoinRequestedAt = rejoinRequestedAt
    )
}

/**
 * Convert list of ConversationEntity to list of domain Conversation models
 */
fun List<ConversationEntity>.toDomain(): List<Conversation> {
    return map { it.toDomain() }
}
