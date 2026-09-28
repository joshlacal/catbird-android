package blue.catbird.services.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import blue.catbird.MainActivity
import blue.catbird.R
import blue.catbird.domain.model.NotificationReason
import blue.catbird.navigation.Routes

data class SocialPushPayload(
    val reason: NotificationReason,
    val uri: String,
    val subject: String?,
    val recipientDid: String?,
    val title: String?,
    val body: String?,
) {
    companion object {
        fun fromData(data: Map<String, String>): SocialPushPayload? {
            val reasonStr = data["reason"] ?: data["type"] ?: return null
            val reason = NotificationReason.fromString(reasonStr)
            if (reason == NotificationReason.UNKNOWN) return null
            val uri = data["uri"] ?: data["notifUri"] ?: return null
            val subject = data["subject"] ?: data["reasonSubject"]
            val recipientDid = data["recipientDid"] ?: data["did"]
            val title = data["title"]
            val body = data["body"] ?: data["message"]
            return SocialPushPayload(
                reason = reason,
                uri = uri,
                subject = subject,
                recipientDid = recipientDid,
                title = title,
                body = body,
            )
        }
    }
}

object SocialNotificationRenderer {

    const val SOCIAL_TAG = "bsky-social"
    const val GROUP_KEY = "bsky-social"

    fun channelIdFor(reason: NotificationReason): String = reason.apiValue

    fun routeFor(payload: SocialPushPayload): String? {
        return when (payload.reason) {
            NotificationReason.LIKE,
            NotificationReason.REPOST,
            NotificationReason.LIKE_VIA_REPOST,
            NotificationReason.REPOST_VIA_REPOST -> {
                val subject = payload.subject
                if (subject != null && subject.contains("app.bsky.feed.post")) {
                    Routes.thread(subject)
                } else {
                    Routes.NOTIFICATIONS
                }
            }

            NotificationReason.REPLY,
            NotificationReason.QUOTE,
            NotificationReason.MENTION,
            NotificationReason.SUBSCRIBED_POST -> {
                Routes.thread(payload.uri)
            }

            NotificationReason.FOLLOW,
            NotificationReason.STARTERPACK_JOINED -> {
                val author = extractHost(payload.uri)
                if (author.isNotBlank()) {
                    Routes.profile(author)
                } else {
                    Routes.NOTIFICATIONS
                }
            }

            NotificationReason.VERIFIED,
            NotificationReason.UNVERIFIED,
            NotificationReason.UNKNOWN -> Routes.NOTIFICATIONS
        }
    }

    private fun extractHost(uriString: String): String {
        return runCatching {
            val parsed = Uri.parse(uriString)
            parsed.host?.takeIf { it.isNotBlank() }
                ?: uriString.substringAfter("at://").substringBefore('/')
        }.getOrDefault("")
    }

    fun show(context: Context, payload: SocialPushPayload) {
        val channelId = channelIdFor(payload.reason)
        val route = routeFor(payload) ?: Routes.NOTIFICATIONS

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("notification_route", route)
            payload.recipientDid?.let { putExtra("notification_recipient_did", it) }
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            payload.uri.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val (defaultTitle, defaultBody) = defaultCopyFor(payload.reason)
        val displayTitle = payload.title?.takeIf { it.isNotBlank() } ?: defaultTitle
        val displayBody = payload.body?.takeIf { it.isNotBlank() } ?: defaultBody

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(displayTitle)
            .setContentText(displayBody)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setGroup(GROUP_KEY)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(
                SOCIAL_TAG,
                payload.uri.hashCode(),
                notification,
            )
        } catch (_: SecurityException) {
            // Ignored if permission was revoked
        }
    }

    private fun defaultCopyFor(reason: NotificationReason): Pair<String, String> = when (reason) {
        NotificationReason.LIKE -> "New like" to "Someone liked your post"
        NotificationReason.REPOST -> "New repost" to "Someone reposted your post"
        NotificationReason.FOLLOW -> "New follower" to "Someone followed you"
        NotificationReason.MENTION -> "New mention" to "Someone mentioned you"
        NotificationReason.REPLY -> "New reply" to "Someone replied to your post"
        NotificationReason.QUOTE -> "New quote" to "Someone quoted your post"
        NotificationReason.LIKE_VIA_REPOST -> "New like" to "Someone liked your repost"
        NotificationReason.REPOST_VIA_REPOST -> "New repost" to "Someone reposted your repost"
        NotificationReason.SUBSCRIBED_POST -> "New post" to "New activity from an account you follow"
        NotificationReason.STARTERPACK_JOINED -> "Starter pack joined" to "Someone joined via your starter pack"
        NotificationReason.VERIFIED -> "Verification" to "You have been verified"
        NotificationReason.UNVERIFIED -> "Verification removed" to "Verification removed from your account"
        NotificationReason.UNKNOWN -> "Bluesky notification" to "New activity on Bluesky"
    }
}
