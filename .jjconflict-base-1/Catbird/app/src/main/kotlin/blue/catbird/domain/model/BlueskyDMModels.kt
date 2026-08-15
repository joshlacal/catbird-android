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
  /** Displayable title built from member names, excluding the current user. */
  fun displayName(currentUserDid: String): String {
    val others = members.filter { it.did != currentUserDid }
    return when {
      others.isEmpty() -> "You"
      others.size == 1 -> others.first().effectiveDisplayName
      else -> others.joinToString(", ") { it.effectiveDisplayName }
    }
  }

  /** Avatars of other participants. */
  fun otherAvatars(currentUserDid: String): List<String?> =
    members.filter { it.did != currentUserDid }.map { it.avatarUrl }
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
  /**
   * If this message is a reply, a lightweight view of the parent message so the
   * UI can render a quoted-parent chip. `null` when the message is not a reply.
   */
  val repliedTo: BlueskyRepliedTo? = null,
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
