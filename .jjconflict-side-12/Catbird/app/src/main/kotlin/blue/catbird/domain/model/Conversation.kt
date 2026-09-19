package blue.catbird.domain.model

import java.util.Date

/**
 * Domain model for MLS conversations
 *
 * Represents a conversation with its metadata and state.
 * This is the domain layer representation, separate from database entities.
 *
 * Use this model in ViewModels and UI layers instead of ConversationEntity.
 */
data class Conversation(
    val conversationID: String,
    val currentUserDID: String,
    val groupId: ByteArray,
    val epoch: Long,
    val title: String?,
    val avatarURL: String?,
    val createdAt: Date,
    val updatedAt: Date,
    val lastMessageAt: Date?,
    val isActive: Boolean,
    val needsRejoin: Boolean,
    val rejoinRequestedAt: Date?,
    val members: List<Member> = emptyList(),
    val unreadCount: Int = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as Conversation

        if (conversationID != other.conversationID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (!groupId.contentEquals(other.groupId)) return false
        if (epoch != other.epoch) return false

        return true
    }

    override fun hashCode(): Int {
        var result = conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + groupId.contentHashCode()
        result = 31 * result + epoch.hashCode()
        return result
    }

    /**
     * Display name for the conversation
     */
    val displayName: String
        get() = title ?: members.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.effectiveDisplayName }
            ?: "New Conversation"

    /**
     * Check if conversation is ready for messaging
     */
    val isReady: Boolean
        get() = isActive

    /**
     * Number of members in the conversation
     */
    val memberCount: Int
        get() = members.size
}
