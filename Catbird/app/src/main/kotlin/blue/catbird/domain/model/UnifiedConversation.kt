package blue.catbird.domain.model

sealed interface UnifiedConversation {
    val id: String
    val title: String
    val lastMessagePreview: String?
    val lastActivityAt: Long // epoch millis
    val unreadCount: Int
    val avatarUrl: String?
    val isMuted: Boolean

    data class Mls(
        override val id: String,
        override val title: String,
        override val lastMessagePreview: String?,
        override val lastActivityAt: Long,
        override val unreadCount: Int,
        override val avatarUrl: String?,
        val mutedUntil: Long?,
        val isGroup: Boolean,
        val isActive: Boolean,
        val needsRejoin: Boolean,
        val memberCount: Int,
    ) : UnifiedConversation {
        override val isMuted: Boolean
            get() = mutedUntil != null && mutedUntil > System.currentTimeMillis()
    }

    data class Bluesky(
        override val id: String,
        override val title: String,
        override val lastMessagePreview: String?,
        override val lastActivityAt: Long,
        override val unreadCount: Int,
        override val avatarUrl: String?,
        override val isMuted: Boolean,
        val convo: BlueskyConvo,
        val otherMemberDid: String? = null,
    ) : UnifiedConversation
}
