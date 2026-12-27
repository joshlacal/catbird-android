package blue.catbird.widgets

import android.content.Context
import androidx.core.content.edit
import blue.catbird.data.local.entities.CachedPostEntity
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import java.time.Duration
import java.time.Instant

data class FeedWidgetPost(
    val authorLabel: String,
    val text: String,
    val postUri: String? = null,
    val timestampLabel: String? = null,
)

data class NotificationWidgetSummary(
    val unreadCount: Int = 0,
    val summaryText: String = "",
    val badgeText: String = "",
    val updatedAtMs: Long = 0L,
)

/**
 * Shared formatting and account-scoped snapshot persistence helpers for Catbird widgets.
 */
object WidgetSnapshotStore {
    private const val PREFS_NAME = "catbird_widget_cache"
    private const val KEY_NOTIF_OWNER = "notif_owner_did"
    private const val KEY_NOTIF_COUNT = "notif_unread_count"
    private const val KEY_NOTIF_SUMMARY = "notif_summary_text"
    private const val KEY_NOTIF_UPDATED_AT = "notif_updated_at_ms"

    const val COMPOSE_DEEP_LINK = "https://bsky.app/intent/compose"
    const val FEEDS_DEEP_LINK = "https://bsky.app/feeds"
    const val NOTIFICATIONS_DEEP_LINK = "https://bsky.app/notifications"

    fun writeNotifications(
        context: Context,
        ownerDid: String,
        summary: NotificationWidgetSummary,
    ) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putString(KEY_NOTIF_OWNER, ownerDid)
                putInt(KEY_NOTIF_COUNT, summary.unreadCount.coerceAtLeast(0))
                putString(KEY_NOTIF_SUMMARY, summary.summaryText)
                putLong(KEY_NOTIF_UPDATED_AT, summary.updatedAtMs)
            }
    }

    fun readNotifications(
        context: Context,
        ownerDid: String,
    ): NotificationWidgetSummary? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedOwner = prefs.getString(KEY_NOTIF_OWNER, null)
        if (cachedOwner != ownerDid) return null
        val count = prefs.getInt(KEY_NOTIF_COUNT, 0).coerceAtLeast(0)
        val summary = prefs.getString(KEY_NOTIF_SUMMARY, "").orEmpty()
        val updatedAt = prefs.getLong(KEY_NOTIF_UPDATED_AT, 0L)
        return NotificationWidgetSummary(
            unreadCount = count,
            summaryText = summary,
            badgeText = formatBadgeCount(count),
            updatedAtMs = updatedAt,
        )
    }

    fun clearNotifications(context: Context) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                clear()
            }
    }

    fun formatBadgeCount(unreadCount: Int): String =
        when {
            unreadCount <= 0 -> ""
            unreadCount >= 30 -> "30+"
            else -> unreadCount.toString()
        }

    fun formatNotificationHeadline(unreadCount: Int): String =
        when {
            unreadCount <= 0 -> "All caught up"
            unreadCount == 1 -> "1 unread notification"
            unreadCount >= 30 -> "30+ unread notifications"
            else -> "$unreadCount unread notifications"
        }

    private val reasonVerbs: Map<NotificationReason, String> =
        mapOf(
            NotificationReason.LIKE to "liked your post",
            NotificationReason.LIKE_VIA_REPOST to "liked your post",
            NotificationReason.REPOST to "reposted your post",
            NotificationReason.REPOST_VIA_REPOST to "reposted your post",
            NotificationReason.FOLLOW to "followed you",
            NotificationReason.MENTION to "mentioned you",
            NotificationReason.REPLY to "replied to you",
            NotificationReason.QUOTE to "quoted your post",
            NotificationReason.STARTERPACK_JOINED to "joined your starter pack",
            NotificationReason.SUBSCRIBED_POST to "posted an update",
            NotificationReason.VERIFIED to "verified your account",
            NotificationReason.UNVERIFIED to "updated verification",
        )

    fun formatNotificationSummary(items: List<NotificationItem>): String {
        val latest = items.firstOrNull() ?: return "Tap to open notifications"
        val author =
            latest.primary.author.displayName
                ?.takeIf { it.isNotBlank() }
                ?: "@${latest.primary.author.handle}"
        val verb = reasonVerbs[latest.primary.reason] ?: "sent a notification"
        val others = latest.additional.size
        return if (others > 0) "$author +$others $verb" else "$author $verb"
    }

    fun CachedPostEntity.toFeedWidgetPost(now: Instant = Instant.now()): FeedWidgetPost {
        val name =
            authorDisplayName?.takeIf { it.isNotBlank() }
                ?: if (authorHandle.startsWith("@")) authorHandle else "@$authorHandle"
        val time = formatCompactAge(createdAt ?: indexedAt, now)
        val authorHeader = if (time != null) "$name · $time" else name
        val body =
            text.trim().ifBlank {
                if (!embedJson.isNullOrBlank()) "Media post" else "Open post"
            }
        return FeedWidgetPost(
            authorLabel = authorHeader,
            text = body,
            postUri = uri.takeIf { it.startsWith("at://") },
            timestampLabel = time,
        )
    }

    fun formatCompactAge(
        isoTimestamp: String?,
        now: Instant = Instant.now(),
    ): String? {
        val instant = isoTimestamp?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
        return instant?.let { parsed ->
            val duration = Duration.between(parsed, now)
            val minutes = duration.toMinutes()
            val hours = duration.toHours()
            val days = duration.toDays()
            when {
                duration.isNegative || minutes < 1 -> "now"
                minutes < 60 -> "${minutes}m"
                hours < 24 -> "${hours}h"
                days < 7 -> "${days}d"
                else -> "${days / 7}w"
            }
        }
    }

    fun maxFeedItemsForMinHeightDp(minHeightDp: Int): Int =
        when {
            minHeightDp >= 220 -> 3
            minHeightDp >= 150 -> 2
            else -> 1
        }
}
