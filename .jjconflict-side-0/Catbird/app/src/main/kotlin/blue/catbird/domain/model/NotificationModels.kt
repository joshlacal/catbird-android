package blue.catbird.domain.model

/**
 * Domain models for Bluesky notifications.
 *
 * These map from the Petrel-generated ATProto notification types to
 * clean domain models consumed by the UI layer.
 */

data class AppNotification(
  val uri: String,
  val cid: String,
  val author: NotificationAuthor,
  val reason: NotificationReason,
  val reasonSubject: String?,
  val record: Any?,
  val isRead: Boolean,
  val indexedAt: String,
)

data class NotificationAuthor(
  val did: String,
  val handle: String,
  val displayName: String?,
  val avatarUrl: String?,
)

enum class NotificationReason(val apiValue: String) {
  LIKE("like"),
  REPOST("repost"),
  FOLLOW("follow"),
  MENTION("mention"),
  REPLY("reply"),
  QUOTE("quote"),
  STARTERPACK_JOINED("starterpack-joined");

  companion object {
    fun fromString(value: String): NotificationReason =
      entries.firstOrNull { it.apiValue == value } ?: LIKE
  }
}

/**
 * A group of notifications with the same reason targeting the same subject.
 *
 * For example, "Alice, Bob, and 3 others liked your post" is one group.
 */
data class NotificationGroup(
  val reason: NotificationReason,
  val authors: List<NotificationAuthor>,
  val subjectUri: String?,
  val subjectText: String?,
  val count: Int,
  val indexedAt: String,
  val isRead: Boolean,
)

data class NotificationPage(
  val notifications: List<AppNotification>,
  val cursor: String?,
  val hasMore: Boolean,
)
