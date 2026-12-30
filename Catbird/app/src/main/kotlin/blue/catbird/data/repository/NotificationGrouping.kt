package blue.catbird.data.repository

import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.util.Tid
import java.time.Duration
import java.time.Instant

object NotificationGrouping {

    private val GROUPABLE = setOf(
        NotificationReason.LIKE,
        NotificationReason.REPOST,
        NotificationReason.FOLLOW,
        NotificationReason.LIKE_VIA_REPOST,
        NotificationReason.REPOST_VIA_REPOST,
        NotificationReason.SUBSCRIBED_POST,
    )

    private val GROUP_WINDOW = Duration.ofHours(48)

    fun canGroup(head: AppNotification, cand: AppNotification): Boolean {
        if (cand.reason !in GROUPABLE) return false
        if (cand.reason != head.reason || cand.reasonSubject != head.reasonSubject) return false
        if (cand.reason == NotificationReason.FOLLOW) {
            if (cand.starterPackUri != head.starterPackUri) return false
            // follow-backs never group
            if (cand.author.isFollowedByViewer || head.author.isFollowedByViewer) return false
        }
        val sameAuthor = cand.author.did == head.author.did
        if (sameAuthor && cand.reason != NotificationReason.SUBSCRIBED_POST) return false
        if (Duration.between(head.indexedAtInstant, cand.indexedAtInstant).abs() >= GROUP_WINDOW) return false
        return true
    }

    fun toKnownType(notif: AppNotification): NotificationType = when (notif.reason) {
        NotificationReason.LIKE -> {
            if (notif.reasonSubject?.contains("app.bsky.feed.generator") == true) {
                NotificationType.FEEDGEN_LIKE
            } else {
                NotificationType.POST_LIKE
            }
        }
        NotificationReason.REPOST -> NotificationType.REPOST
        NotificationReason.FOLLOW -> NotificationType.FOLLOW
        NotificationReason.MENTION -> NotificationType.MENTION
        NotificationReason.REPLY -> NotificationType.REPLY
        NotificationReason.QUOTE -> NotificationType.QUOTE
        NotificationReason.STARTERPACK_JOINED -> NotificationType.STARTERPACK_JOINED
        NotificationReason.VERIFIED -> NotificationType.VERIFIED
        NotificationReason.UNVERIFIED -> NotificationType.UNVERIFIED
        NotificationReason.LIKE_VIA_REPOST -> NotificationType.LIKE_VIA_REPOST
        NotificationReason.REPOST_VIA_REPOST -> NotificationType.REPOST_VIA_REPOST
        NotificationReason.SUBSCRIBED_POST -> NotificationType.SUBSCRIBED_POST
        NotificationReason.UNKNOWN -> NotificationType.UNKNOWN
    }

    fun getSubjectUri(type: NotificationType, notif: AppNotification): String? = when (type) {
        NotificationType.REPLY,
        NotificationType.QUOTE,
        NotificationType.MENTION,
        NotificationType.SUBSCRIBED_POST -> notif.uri

        NotificationType.POST_LIKE,
        NotificationType.REPOST,
        NotificationType.LIKE_VIA_REPOST,
        NotificationType.REPOST_VIA_REPOST -> {
            listOfNotNull(notif.recordSubjectUri, notif.reasonSubject)
                .firstOrNull { it.contains("app.bsky.feed.post") }
                ?: notif.recordSubjectUri
                ?: notif.reasonSubject
        }

        NotificationType.FEEDGEN_LIKE -> notif.reasonSubject
        NotificationType.STARTERPACK_JOINED -> notif.uri
        NotificationType.FOLLOW,
        NotificationType.VERIFIED,
        NotificationType.UNVERIFIED,
        NotificationType.UNKNOWN -> notif.reasonSubject ?: notif.uri
    }

    fun isFollowBack(notif: AppNotification): Boolean {
        if (notif.reason != NotificationReason.FOLLOW) return false
        if (!notif.author.isFollowedByViewer) return false
        val followingUri = notif.author.followingUri ?: return true
        val rkey = followingUri.substringAfterLast('/')
        val followCreatedAtMicros = Tid.timestampMicros(rkey) ?: return true
        val recordCreatedAtMillis = notif.recordCreatedAt?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        } ?: return true
        val candCreatedAtMicros = recordCreatedAtMillis * 1000L
        return candCreatedAtMicros > followCreatedAtMicros
    }

    fun group(notifs: List<AppNotification>): List<NotificationItem> {
        val groups = mutableListOf<MutableGroup>()
        val buckets = HashMap<GroupBucketKey, MutableList<MutableGroup>>()

        for (notif in notifs) {
            val type = toKnownType(notif)
            if (type == NotificationType.UNKNOWN) continue

            val isGroupable =
                notif.reason in GROUPABLE &&
                    !(notif.reason == NotificationReason.FOLLOW && notif.author.isFollowedByViewer)

            if (!isGroupable) {
                groups.add(
                    MutableGroup(
                        primary = notif,
                        type = type,
                        subjectUri = getSubjectUri(type, notif),
                        subjectStarterPackName = notif.starterPackName,
                        isFollowBack = isFollowBack(notif),
                    ),
                )
            } else {
                val bucketKey =
                    GroupBucketKey(
                        reason = notif.reason,
                        reasonSubject = notif.reasonSubject,
                        starterPackUri = if (notif.reason == NotificationReason.FOLLOW) notif.starterPackUri else null,
                    )
                val bucket = buckets[bucketKey]
                val matchingGroup = bucket?.firstOrNull { canGroup(it.primary, notif) }
                if (matchingGroup != null) {
                    matchingGroup.additional.add(notif)
                } else {
                    val newGroup =
                        MutableGroup(
                            primary = notif,
                            type = type,
                            subjectUri = getSubjectUri(type, notif),
                            subjectStarterPackName = notif.starterPackName,
                            isFollowBack = isFollowBack(notif),
                        )
                    groups.add(newGroup)
                    buckets.getOrPut(bucketKey) { mutableListOf() }.add(newGroup)
                }
            }
        }

        return groups.map { g ->
            NotificationItem(
                key = "notif-${g.primary.uri}-${g.primary.reason.apiValue}",
                type = g.type,
                primary = g.primary,
                additional = g.additional.toList(),
                subjectUri = g.subjectUri,
                subjectPost = null,
                subjectStarterPackName = g.subjectStarterPackName,
                isFollowBack = g.isFollowBack,
            )
        }
    }

    private data class GroupBucketKey(
        val reason: NotificationReason,
        val reasonSubject: String?,
        val starterPackUri: String?,
    )

    private class MutableGroup(
        val primary: AppNotification,
        val type: NotificationType,
        val subjectUri: String?,
        val subjectStarterPackName: String?,
        val isFollowBack: Boolean,
        val additional: MutableList<AppNotification> = mutableListOf(),
    )
}
