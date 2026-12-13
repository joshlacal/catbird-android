package blue.catbird.services.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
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
    val actorDid: String? = null,
    val replyParentUri: String? = null,
    val threadRootUri: String? = null,
    val labels: List<String> = emptyList(),
    val actorFollowed: Boolean = false,
) {
    companion object {
        fun fromData(data: Map<String, String>): SocialPushPayload? {
            val reasonStr = data["reason"] ?: data["type"] ?: return null
            val reason = NotificationReason.fromString(reasonStr)
            if (reason == NotificationReason.UNKNOWN) return null
            val actorDid = data["actorDid"] ?: data["actor_did"] ?: data["senderDid"] ?: data["sender_did"]
            val eventPath = data["eventPath"] ?: data["event_path"]
            val derivedUri =
                if (!actorDid.isNullOrBlank() && !eventPath.isNullOrBlank()) {
                    "at://$actorDid/$eventPath"
                } else {
                    null
                }
            val subject = data["subject"] ?: data["subjectUri"] ?: data["subject_uri"] ?: data["reasonSubject"]
            val uri = data["uri"] ?: data["notifUri"] ?: derivedUri ?: subject ?: return null
            val recipientDid = data["recipientDid"] ?: data["recipient_did"] ?: data["did"]
            val title = data["title"]
            val body = data["body"] ?: data["message"]
            val replyParentUri = data["replyParentUri"] ?: data["reply_parent_uri"] ?: data["parentUri"] ?: data["parent_uri"]
            val threadRootUri = data["threadRootUri"] ?: data["thread_root_uri"] ?: data["replyRootUri"] ?: data["reply_root_uri"]
            val labels =
                (data["labels"] ?: data["spamLabels"] ?: data["spam_labels"] ?: data["spamLabel"] ?: data["spam_label"])
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
            val actorFollowed =
                listOf("actorFollowed", "actor_followed", "isFollowed", "is_followed").any { key ->
                    val v = data[key]?.trim()?.lowercase()
                    v == "true" || v == "1"
                }
            return SocialPushPayload(
                reason = reason,
                uri = uri,
                subject = subject,
                recipientDid = recipientDid,
                title = title,
                body = body,
                actorDid = actorDid,
                replyParentUri = replyParentUri,
                threadRootUri = threadRootUri,
                labels = labels,
                actorFollowed = actorFollowed,
            )
        }
    }
}

object SocialNotificationRenderer {

    const val SOCIAL_TAG = "bsky-social"
    const val GROUP_KEY = "bsky-social"

    fun shouldSuppressPush(
        data: Map<String, String>,
        payload: SocialPushPayload,
    ): Boolean {
        if (NotificationSpamShield.evaluatePushData(data, payload.recipientDid).isSuppressed) {
            return true
        }
        if (payload.labels.any { NotificationSpamShield.isSpamLabelValue(it) }) {
            return true
        }
        return NotificationSpamShield.evaluateStructuralCloak(
            reason = payload.reason.apiValue,
            postUri = payload.uri,
            authorDid = payload.actorDid,
            replyParentUri = payload.replyParentUri,
            replyRootUri = payload.threadRootUri,
            recipientDid = payload.recipientDid,
            isAuthorFollowed = payload.actorFollowed,
        ) != null
    }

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
            val parsed = uriString.toUri()
            parsed.host?.takeIf { it.isNotBlank() }
                ?: uriString.substringAfter("at://").substringBefore('/')
        }.getOrDefault("")
    }

    fun show(context: Context, payload: SocialPushPayload) {
        val channelId = channelIdFor(payload.reason)
        val route = routeFor(payload) ?: Routes.NOTIFICATIONS

        val intent = Intent(context, NotificationTrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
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
