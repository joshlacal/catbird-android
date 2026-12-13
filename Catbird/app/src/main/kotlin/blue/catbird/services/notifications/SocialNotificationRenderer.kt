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
        private val FOLLOWED_FLAG_KEYS = listOf("actorFollowed", "actor_followed", "isFollowed", "is_followed")

        fun fromData(data: Map<String, String>): SocialPushPayload? {
            val reason =
                data
                    .firstSocialValue("reason", "type")
                    ?.let(NotificationReason::fromString)
                    ?.takeIf { it != NotificationReason.UNKNOWN }
                    ?: return null
            val actorDid = data.firstSocialValue("actorDid", "actor_did", "senderDid", "sender_did")
            val subject = data.firstSocialValue("subject", "subjectUri", "subject_uri", "reasonSubject")
            val uri = resolvePushNotificationUri(data, actorDid, subject) ?: return null
            return SocialPushPayload(
                reason = reason,
                uri = uri,
                subject = subject,
                recipientDid = data.firstSocialValue("recipientDid", "recipient_did", "did"),
                title = data["title"],
                body = data.firstSocialValue("body", "message"),
                actorDid = actorDid,
                replyParentUri =
                    data.firstSocialValue("replyParentUri", "reply_parent_uri", "parentUri", "parent_uri"),
                threadRootUri =
                    data.firstSocialValue("threadRootUri", "thread_root_uri", "replyRootUri", "reply_root_uri"),
                labels = parsePushLabels(data),
                actorFollowed = parseFollowedFlag(data),
            )
        }

        private fun resolvePushNotificationUri(
            data: Map<String, String>,
            actorDid: String?,
            subject: String?,
        ): String? {
            val eventPath = data.firstSocialValue("eventPath", "event_path")
            val derivedUri =
                if (!actorDid.isNullOrBlank() && !eventPath.isNullOrBlank()) "at://$actorDid/$eventPath" else null
            return data.firstSocialValue("uri", "notifUri") ?: derivedUri ?: subject
        }

        private fun parsePushLabels(data: Map<String, String>): List<String> =
            data
                .firstSocialValue("labels", "spamLabels", "spam_labels", "spamLabel", "spam_label")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

        private fun parseFollowedFlag(data: Map<String, String>): Boolean =
            FOLLOWED_FLAG_KEYS.any { key ->
                val v = data[key]?.trim()?.lowercase()
                v == "true" || v == "1"
            }

        private fun Map<String, String>.firstSocialValue(vararg keys: String): String? = keys.firstNotNullOfOrNull { this[it] }
    }
}

object SocialNotificationRenderer {
    const val SOCIAL_TAG = "bsky-social"
    const val GROUP_KEY = "bsky-social"

    fun shouldSuppressPush(
        data: Map<String, String>,
        payload: SocialPushPayload,
    ): Boolean =
        NotificationSpamShield.evaluatePushData(data, payload.recipientDid).isSuppressed ||
            payload.labels.any { NotificationSpamShield.isSpamLabelValue(it) } ||
            NotificationSpamShield.evaluateStructuralCloak(
                reason = payload.reason.apiValue,
                postUri = payload.uri,
                authorDid = payload.actorDid,
                replyParentUri = payload.replyParentUri,
                replyRootUri = payload.threadRootUri,
                recipientDid = payload.recipientDid,
                isAuthorFollowed = payload.actorFollowed,
            ) != null

    fun channelIdFor(reason: NotificationReason): String = reason.apiValue

    fun routeFor(payload: SocialPushPayload): String? =
        when (payload.reason) {
            NotificationReason.LIKE,
            NotificationReason.REPOST,
            NotificationReason.LIKE_VIA_REPOST,
            NotificationReason.REPOST_VIA_REPOST,
            -> {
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
            NotificationReason.SUBSCRIBED_POST,
            -> {
                Routes.thread(payload.uri)
            }

            NotificationReason.FOLLOW,
            NotificationReason.STARTERPACK_JOINED,
            -> {
                val author = extractHost(payload.uri)
                if (author.isNotBlank()) {
                    Routes.profile(author)
                } else {
                    Routes.NOTIFICATIONS
                }
            }

            NotificationReason.VERIFIED,
            NotificationReason.UNVERIFIED,
            NotificationReason.UNKNOWN,
            -> Routes.NOTIFICATIONS
        }

    private fun extractHost(uriString: String): String =
        runCatching {
            val parsed = uriString.toUri()
            parsed.host?.takeIf { it.isNotBlank() }
                ?: uriString.substringAfter("at://").substringBefore('/')
        }.getOrDefault("")

    fun show(
        context: Context,
        payload: SocialPushPayload,
    ) {
        val channelId = channelIdFor(payload.reason)
        val route = routeFor(payload) ?: Routes.NOTIFICATIONS

        val intent =
            Intent(context, NotificationTrampolineActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("notification_route", route)
                payload.recipientDid?.let { putExtra("notification_recipient_did", it) }
            }

        val pendingIntent =
            PendingIntent.getActivity(
                context,
                payload.uri.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val (defaultTitle, defaultBody) = defaultCopyFor(payload.reason)
        val displayTitle = payload.title?.takeIf { it.isNotBlank() } ?: defaultTitle
        val displayBody = payload.body?.takeIf { it.isNotBlank() } ?: defaultBody

        val notification =
            NotificationCompat
                .Builder(context, channelId)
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

    private fun defaultCopyFor(reason: NotificationReason): Pair<String, String> =
        when (reason) {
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
