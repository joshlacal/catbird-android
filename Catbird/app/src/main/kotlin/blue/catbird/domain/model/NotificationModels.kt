package blue.catbird.domain.model

import java.time.Instant

/**
 * Domain models for Bluesky notifications.
 *
 * Maps from Petrel-generated ATProto notification types to domain models
 * consumed by the UI and notifications subsystem.
 */

enum class NotificationFilter {
    ALL,
    MENTIONS,
}

enum class NotificationType {
    POST_LIKE,
    FEEDGEN_LIKE,
    REPOST,
    FOLLOW,
    MENTION,
    REPLY,
    QUOTE,
    STARTERPACK_JOINED,
    VERIFIED,
    UNVERIFIED,
    LIKE_VIA_REPOST,
    REPOST_VIA_REPOST,
    SUBSCRIBED_POST,
    UNKNOWN,
}

data class NotificationAuthor(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
    val isFollowedByViewer: Boolean = false,
    val followingUri: String? = null,
    val labels: List<LabelValue> = emptyList(),
    val verification: VerificationState? = null,
)

enum class NotificationReason(
    val apiValue: String,
) {
    LIKE("like"),
    REPOST("repost"),
    FOLLOW("follow"),
    MENTION("mention"),
    REPLY("reply"),
    QUOTE("quote"),
    STARTERPACK_JOINED("starterpack-joined"),
    LIKE_VIA_REPOST("like-via-repost"),
    REPOST_VIA_REPOST("repost-via-repost"),
    SUBSCRIBED_POST("subscribed-post"),
    VERIFIED("verified"),
    UNVERIFIED("unverified"),
    UNKNOWN(""),
    ;

    companion object {
        fun fromString(value: String): NotificationReason = entries.firstOrNull { it.apiValue == value } ?: UNKNOWN
    }
}

data class AppNotification(
    val uri: String,
    val cid: String,
    val author: NotificationAuthor,
    val reason: NotificationReason,
    val reasonSubject: String?,
    val record: Any?,
    val isRead: Boolean,
    val indexedAt: String,
    val starterPackUri: String? = null,
    val starterPackName: String? = null,
    val recordSubjectUri: String? = null,
    val recordCreatedAt: String? = null,
    val labels: List<LabelValue> = emptyList(),
) {
    val indexedAtInstant: Instant by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { Instant.parse(indexedAt) }.getOrDefault(Instant.EPOCH)
    }
}

data class NotificationItem(
    val key: String,
    val type: NotificationType,
    val primary: AppNotification,
    val additional: List<AppNotification> = emptyList(),
    val subjectUri: String? = null,
    val subjectPost: FeedPost? = null,
    val subjectStarterPackName: String? = null,
    val isFollowBack: Boolean = false,
) {
    val isUnread: Boolean
        get() = !primary.isRead || additional.any { !it.isRead }

    val authors: List<NotificationAuthor> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (additional.isEmpty()) {
            listOf(primary.author)
        } else {
            buildList(additional.size + 1) {
                add(primary.author)
                additional.forEach { add(it.author) }
            }.distinctBy { it.did }
        }
    }
}

data class NotificationFeedPage(
    val items: List<NotificationItem>,
    val cursor: String?,
    val seenAt: Instant,
    val unreadCountOnPage: Int,
)

/** Legacy compatibility models */
data class NotificationPage(
    val notifications: List<AppNotification>,
    val cursor: String?,
    val hasMore: Boolean,
)
