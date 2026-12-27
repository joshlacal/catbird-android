package blue.catbird.domain.model

import java.util.Date

/**
 * Domain models for Bluesky native DMs (chat.bsky namespace).
 *
 * These are distinct from MLS [Conversation] / [Message] models used for
 * end-to-end encrypted group chat.
 */

data class BlueskyConvo(
    val id: String,
    val rev: String,
    val members: List<BlueskyProfile>,
    val lastMessage: BlueskyMessage?,
    val unreadCount: Int,
    val muted: Boolean,
    val status: String?,
) {
    val lastMessageAt: Date?
        get() = lastMessage?.sentAt

    /** Members excluding the current user. Returns empty when [currentUserDid] is null or blank. */
    fun otherMembers(currentUserDid: String?): List<BlueskyProfile> {
        if (currentUserDid.isNullOrBlank()) return emptyList()
        return members.filter { it.did != currentUserDid }
    }

    /** Primary non-viewer participant, or `null` when none can be resolved safely. */
    fun primaryPartner(currentUserDid: String?): BlueskyProfile? = otherMembers(currentUserDid).firstOrNull()

    /** Displayable title built from member names, excluding the current user. */
    fun displayName(currentUserDid: String): String {
        val others = otherMembers(currentUserDid)
        return when {
            others.isEmpty() -> "You"
            others.size == 1 -> others.first().effectiveDisplayName
            else -> others.joinToString(", ") { it.effectiveDisplayName }
        }
    }

    /** First participant other than the current user, or `null` when unavailable. */
    fun otherMember(currentUserDid: String): BlueskyProfile? =
        if (currentUserDid.isBlank()) null else members.firstOrNull { it.did != currentUserDid }

    /** Avatars of other participants. */
    fun otherAvatars(currentUserDid: String): List<String?> = otherMembers(currentUserDid).map { it.avatarUrl }
}

data class BlueskyMessage(
    val id: String,
    val rev: String,
    val senderDid: String,
    val text: String,
    val sentAt: Date,
    /** `true` when the sender is the currently-authenticated user. */
    val isFromMe: Boolean = false,
    val isDeleted: Boolean = false,
    /** Optimistic send: message is not yet confirmed by server. */
    val isPending: Boolean = false,
    val deliveryStatus: MessageDeliveryStatus = if (isPending) MessageDeliveryStatus.PENDING else MessageDeliveryStatus.DELIVERED,
    val errorMessage: String? = null,
    /**
     * If this message is a reply, a lightweight view of the parent message so the
     * UI can render a quoted-parent chip. `null` when the message is not a reply.
     */
    val repliedTo: BlueskyRepliedTo? = null,
    val reactions: List<BlueskyReaction> = emptyList(),
    val embed: BlueskyMessageEmbed? = null,
    /** Rich-text facets from the server (UTF-8 byte offsets); empty → render-time detection. */
    val facets: List<RichTextFacet> = emptyList(),
)

/**
 * Lightweight, single-level view of the message a [BlueskyMessage] is replying to.
 *
 * Mirrors `chat.bsky.convo.defs#messageView.replyTo` (only one level is ever
 * embedded). When the parent cannot be shown — it was deleted, or was sent
 * before the viewer joined the group — [isUnavailable] is `true` and the other
 * fields may be blank.
 */
data class BlueskyRepliedTo(
    val id: String,
    val senderDid: String,
    val textPreview: String,
    val isUnavailable: Boolean = false,
)

data class BlueskyProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val chatDisabled: Boolean = false,
) {
    val effectiveDisplayName: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: "@$handle"
}

data class ConvoPage(
    val conversations: List<BlueskyConvo>,
    val cursor: String?,
) {
    val hasMore: Boolean get() = cursor != null
}

data class MessagePage(
    val messages: List<BlueskyMessage>,
    val cursor: String?,
) {
    val hasMore: Boolean get() = cursor != null
}

data class UnreadCounts(
    val accepted: Int,
    val requests: Int,
) {
    companion object {
        const val CAP = 100
    }
}

data class ConvoAvailability(
    val canChat: Boolean,
    val existingConvo: BlueskyConvo?,
)

data class BlueskyReaction(
    val value: String,
    val senderDid: String,
    val createdAt: Date,
)

data class BlueskyEmbedInput(
    val postUri: String,
    val postCid: String,
)

data class BlueskyEmbedMediaThumbnail(
    val thumbUrl: String,
    val alt: String? = null,
    val isVideo: Boolean = false,
)

sealed interface BlueskyMessageEmbed {
    data class Post(
        val uri: String,
        val cid: String,
        val authorDid: String,
        val authorHandle: String,
        val authorDisplayName: String?,
        val authorAvatarUrl: String?,
        val text: String,
        val mediaCount: Int,
        val indexedAt: Date,
        val labels: List<String>,
        val mediaThumbnails: List<BlueskyEmbedMediaThumbnail> = emptyList(),
    ) : BlueskyMessageEmbed

    data class Feed(
        val uri: String,
        val cid: String,
        val displayName: String,
        val creatorDid: String,
        val creatorHandle: String,
        val description: String?,
        val avatarUrl: String?,
        val likeCount: Int?,
    ) : BlueskyMessageEmbed

    data class ListRecord(
        val uri: String,
        val cid: String,
        val name: String,
        val creatorDid: String,
        val creatorHandle: String,
        val purpose: String,
        val description: String?,
        val avatarUrl: String?,
        val listItemCount: Int?,
    ) : BlueskyMessageEmbed

    data class Labeler(
        val uri: String,
        val cid: String,
        val creatorDid: String,
        val creatorHandle: String,
        val creatorDisplayName: String?,
        val avatarUrl: String?,
        val description: String?,
        val likeCount: Int?,
    ) : BlueskyMessageEmbed

    data class StarterPack(
        val uri: String,
        val cid: String,
        val name: String,
        val creatorDid: String,
        val creatorHandle: String,
        val description: String?,
        val listItemCount: Int?,
        val joinedAllTimeCount: Int?,
    ) : BlueskyMessageEmbed

    data class GroupInvite(
        val code: String?,
        val name: String?,
        val memberCount: Int?,
        val memberLimit: Int?,
        val isAvailable: Boolean,
    ) : BlueskyMessageEmbed

    data object NotFound : BlueskyMessageEmbed

    data object Blocked : BlueskyMessageEmbed

    data object Unsupported : BlueskyMessageEmbed
}

sealed interface ChatLogEntry {
    val rev: String
    val convoId: String

    data class MessageCreated(
        override val rev: String,
        override val convoId: String,
        val message: BlueskyMessage,
    ) : ChatLogEntry

    data class MessageDeleted(
        override val rev: String,
        override val convoId: String,
        val messageId: String,
    ) : ChatLogEntry

    data class ReactionChanged(
        override val rev: String,
        override val convoId: String,
        val message: BlueskyMessage,
    ) : ChatLogEntry

    data class ConvoRead(
        override val rev: String,
        override val convoId: String,
    ) : ChatLogEntry

    data class ConvoAccepted(
        override val rev: String,
        override val convoId: String,
    ) : ChatLogEntry

    data class ConvoLeft(
        override val rev: String,
        override val convoId: String,
    ) : ChatLogEntry

    data class ConvoMuteChanged(
        override val rev: String,
        override val convoId: String,
        val muted: Boolean,
    ) : ChatLogEntry

    data class ConvoBegan(
        override val rev: String,
        override val convoId: String,
    ) : ChatLogEntry

    data class Ignored(
        override val rev: String,
        override val convoId: String,
    ) : ChatLogEntry
}

data class ChatLogPage(
    val entries: List<ChatLogEntry>,
    val cursor: String?,
)
