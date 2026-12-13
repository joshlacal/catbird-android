package blue.catbird.services.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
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
    val subtitle: String? = null,
    val actorDid: String? = null,
    val actorLabel: String? = null,
    val threadId: String? = null,
    val collapseKey: String? = null,
    val interruptionLevel: String? = null,
    val replyParentUri: String? = null,
    val threadRootUri: String? = null,
    val labels: List<String> = emptyList(),
    val actorFollowed: Boolean = false,
) {
    companion object {
        private val FOLLOWED_FLAG_KEYS = listOf("actorFollowed", "actor_followed", "isFollowed", "is_followed")

        private fun parseReason(raw: String): NotificationReason =
            when (raw) {
                "via_like" -> NotificationReason.LIKE_VIA_REPOST
                "via_repost" -> NotificationReason.REPOST_VIA_REPOST
                "activity_post", "activity_reply" -> NotificationReason.SUBSCRIBED_POST
                else -> NotificationReason.fromString(raw)
            }

        fun fromData(data: Map<String, String>): SocialPushPayload? {
            val reason =
                data
                    .firstSocialValue("reason", "type")
                    ?.let(::parseReason)
                    ?.takeIf { it != NotificationReason.UNKNOWN }
                    ?: return null
            val actorDid = data.firstSocialValue("actorDid", "actor_did", "senderDid", "sender_did")
            val subject = data.firstSocialValue("subject", "subjectUri", "subject_uri", "reasonSubject")
            val uri = resolvePushNotificationUri(data, reason, actorDid, subject) ?: return null

            return SocialPushPayload(
                reason = reason,
                uri = uri,
                subject = subject,
                recipientDid = data.firstSocialValue("recipientDid", "recipient_did", "did"),
                title = data["title"]?.takeIf { it.isNotBlank() },
                body = data.firstSocialValue("body", "message"),
                subtitle = data.firstSocialValue("subtitle"),
                actorDid = actorDid,
                actorLabel = data.firstSocialValue("actorLabel", "actor_label"),
                threadId = data.firstSocialValue("threadId", "thread_id"),
                collapseKey = data.firstSocialValue("collapseKey", "collapse_key"),
                interruptionLevel = data.firstSocialValue("interruptionLevel", "interruption_level"),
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
            reason: NotificationReason,
            actorDid: String?,
            subject: String?,
        ): String? {
            val eventPath = data.firstSocialValue("eventPath", "event_path")?.trimStart('/')
            val derivedUri =
                if (!actorDid.isNullOrBlank() && !eventPath.isNullOrBlank()) {
                    "at://$actorDid/$eventPath"
                } else if (reason == NotificationReason.FOLLOW && !actorDid.isNullOrBlank()) {
                    "at://$actorDid/app.bsky.graph.follow"
                } else {
                    null
                }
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

        private fun Map<String, String>.firstSocialValue(vararg keys: String): String? =
            keys.firstNotNullOfOrNull { this[it]?.takeIf(String::isNotBlank) }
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

    fun channelIdFor(reason: NotificationReason): String =
        when (reason) {
            NotificationReason.LIKE -> NotificationHelper.CHANNEL_ID_LIKE
            NotificationReason.REPOST -> NotificationHelper.CHANNEL_ID_REPOST
            NotificationReason.FOLLOW -> NotificationHelper.CHANNEL_ID_FOLLOW
            NotificationReason.LIKE_VIA_REPOST -> NotificationHelper.CHANNEL_ID_LIKE_VIA_REPOST
            NotificationReason.REPOST_VIA_REPOST -> NotificationHelper.CHANNEL_ID_REPOST_VIA_REPOST
            NotificationReason.REPLY,
            NotificationReason.MENTION,
            NotificationReason.QUOTE,
            NotificationReason.SUBSCRIBED_POST,
            -> reason.apiValue
            NotificationReason.STARTERPACK_JOINED,
            NotificationReason.VERIFIED,
            NotificationReason.UNVERIFIED,
            NotificationReason.UNKNOWN,
            -> NotificationReason.SUBSCRIBED_POST.apiValue
        }

    fun isSpeechReason(reason: NotificationReason): Boolean =
        reason == NotificationReason.REPLY ||
            reason == NotificationReason.MENTION ||
            reason == NotificationReason.QUOTE

    fun isPassiveReactionReason(reason: NotificationReason): Boolean =
        reason == NotificationReason.LIKE ||
            reason == NotificationReason.REPOST ||
            reason == NotificationReason.FOLLOW ||
            reason == NotificationReason.LIKE_VIA_REPOST ||
            reason == NotificationReason.REPOST_VIA_REPOST

    fun groupKeyFor(payload: SocialPushPayload): String =
        payload.threadId?.takeIf { it.isNotBlank() }
            ?: "${payload.reason.apiValue}:${payload.subject ?: payload.uri}"

    fun notificationIdFor(payload: SocialPushPayload): Int =
        when (payload.reason) {
            NotificationReason.LIKE,
            NotificationReason.REPOST,
            NotificationReason.LIKE_VIA_REPOST,
            NotificationReason.REPOST_VIA_REPOST,
            ->
                (payload.collapseKey?.takeIf { it.isNotBlank() } ?: "${payload.reason.apiValue}:${payload.subject ?: payload.uri}")
                    .hashCode()
            else -> payload.uri.hashCode()
        }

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
        val notificationId = notificationIdFor(payload)
        val groupKey = groupKeyFor(payload)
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
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val (defaultTitle, defaultBody) = defaultCopyFor(payload.reason)
        val displayTitle = payload.title?.takeIf { it.isNotBlank() } ?: defaultTitle
        val displayBody = payload.body?.takeIf { it.isNotBlank() } ?: defaultBody

        val builder =
            NotificationCompat
                .Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(displayTitle)
                .setContentText(displayBody)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setGroup(groupKey)

        payload.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
            builder.setSubText(subtitle)
        }

        if (isSpeechReason(payload.reason)) {
            applySpeechStyle(builder, payload, displayTitle, displayBody)
        } else if (isPassiveReactionReason(payload.reason) || payload.interruptionLevel == "passive") {
            applyBigTextStyle(
                builder = builder,
                payload = payload,
                displayBody = displayBody,
                priority = NotificationCompat.PRIORITY_LOW,
                silent = true,
            )
        } else {
            applyBigTextStyle(
                builder = builder,
                payload = payload,
                displayBody = displayBody,
                priority = NotificationCompat.PRIORITY_DEFAULT,
                silent = false,
            )
        }

        try {
            NotificationManagerCompat.from(context).notify(
                SOCIAL_TAG,
                notificationId,
                builder.build(),
            )
        } catch (_: SecurityException) {
            // Ignored if permission was revoked
        }
    }

    private fun applySpeechStyle(
        builder: NotificationCompat.Builder,
        payload: SocialPushPayload,
        displayTitle: String,
        displayBody: String,
    ) {
        val speakerName =
            payload.actorLabel?.takeIf { it.isNotBlank() }
                ?: payload.actorDid?.takeIf { it.isNotBlank() }
                ?: displayTitle
        val speakerKey = payload.actorDid?.takeIf { it.isNotBlank() } ?: speakerName
        val userPerson =
            Person
                .Builder()
                .setName("You")
                .setKey(payload.recipientDid?.takeIf { it.isNotBlank() } ?: "user_self")
                .build()
        val speakerPerson =
            Person
                .Builder()
                .setName(speakerName)
                .setKey(speakerKey)
                .build()

        val messagingStyle =
            NotificationCompat
                .MessagingStyle(userPerson)
                .setGroupConversation(false)
                .addMessage(displayBody, System.currentTimeMillis(), speakerPerson)

        builder
            .setStyle(messagingStyle)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
    }

    private fun applyBigTextStyle(
        builder: NotificationCompat.Builder,
        payload: SocialPushPayload,
        displayBody: String,
        priority: Int,
        silent: Boolean,
    ) {
        val bigTextStyle = NotificationCompat.BigTextStyle().bigText(displayBody)
        val subtitle = payload.subtitle?.takeIf { it.isNotBlank() }
        if (subtitle != null) {
            bigTextStyle.setSummaryText(subtitle)
        }
        builder
            .setStyle(bigTextStyle)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(priority)
            .setSilent(silent)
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
