package blue.catbird.services.notifications

import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.prefs.model.ModerationPrefs
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationReason
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class NotificationSpamShieldTest {
    private val viewerDid = "did:plc:viewer123"
    private val spammerDid = "did:plc:carlos128p"
    private val friendDid = "did:plc:friend456"

    private fun notification(
        authorDid: String = spammerDid,
        reason: NotificationReason = NotificationReason.MENTION,
        slug: String = "post1",
        isFollowed: Boolean = false,
        parentUri: String? = null,
        rootUri: String? = null,
        labels: List<LabelValue> = emptyList(),
        authorLabels: List<LabelValue> = emptyList(),
    ): AppNotification {
        val postUri = "at://$authorDid/app.bsky.feed.post/$slug"
        val record =
            buildJsonObject {
                put("text", "Hello @viewer")
                if (parentUri != null) {
                    putJsonObject("reply") {
                        putJsonObject("parent") { put("uri", parentUri) }
                        putJsonObject("root") { put("uri", rootUri ?: parentUri) }
                    }
                }
            }
        return AppNotification(
            uri = postUri,
            cid = "bafy$slug",
            author =
                NotificationAuthor(
                    did = authorDid,
                    handle = "user.bsky.social",
                    displayName = "User",
                    avatarUrl = null,
                    isFollowedByViewer = isFollowed,
                    followingUri = if (isFollowed) "at://$viewerDid/app.bsky.graph.follow/1" else null,
                    labels = authorLabels,
                ),
            reason = reason,
            reasonSubject = null,
            record = record,
            isRead = false,
            indexedAt = "2026-12-12T12:00:00Z",
            labels = labels,
        )
    }

    @Test
    fun catbirdAndBlueskySpamLabelsSuppressNotifications() {
        val values = listOf("cloaked-reply", "mention-spam", "solicitation-funnel", "compromised-account", "spam")
        for (value in values) {
            val notif =
                notification(
                    labels =
                        listOf(
                            LabelValue(
                                value = value,
                                src = "did:web:labeler.catbird.blue",
                                uri = "at://$spammerDid/app.bsky.feed.post/post1",
                                cts = "2026-12-12T12:00:00Z",
                            ),
                        ),
                )
            val verdict = NotificationSpamShield.evaluateNotification(notif, viewerDid = viewerDid)
            assertTrue("Expected $value to suppress", verdict.isSuppressed)
            assertEquals("spam_label", verdict.reasonCode)
        }
    }

    @Test
    fun untrustedLabelerAndNegatedSpamLabelsDoNotSuppress() {
        val now = Instant.parse("2026-12-13T12:00:00Z")
        val uri = "at://$friendDid/app.bsky.feed.post/post1"

        val untrusted =
            notification(
                authorDid = friendDid,
                labels =
                    listOf(
                        LabelValue(
                            value = "mention-spam",
                            src = "did:web:stranger.test",
                            uri = uri,
                            cts = "2026-12-12T12:00:00Z",
                        ),
                    ),
            )
        assertFalse(NotificationSpamShield.evaluateNotification(untrusted, viewerDid = viewerDid, now = now).isSuppressed)

        val negated =
            notification(
                authorDid = friendDid,
                labels =
                    listOf(
                        LabelValue(
                            value = "compromised-account",
                            src = "did:web:labeler.catbird.blue",
                            uri = uri,
                            cts = "2026-12-12T12:00:00Z",
                        ),
                        LabelValue(
                            value = "compromised-account",
                            src = "did:web:labeler.catbird.blue",
                            uri = uri,
                            cts = "2026-12-12T13:00:00Z",
                            neg = true,
                        ),
                    ),
            )
        assertFalse(NotificationSpamShield.evaluateNotification(negated, viewerDid = viewerDid, now = now).isSuppressed)
    }

    @Test
    fun expiredAndIgnoredSpamLabelsDoNotSuppress() {
        val now = Instant.parse("2026-12-13T12:00:00Z")
        val uri = "at://$friendDid/app.bsky.feed.post/post1"

        val expired =
            notification(
                authorDid = friendDid,
                labels =
                    listOf(
                        LabelValue(
                            value = "compromised-account",
                            src = "did:web:labeler.catbird.blue",
                            uri = uri,
                            cts = "2026-12-10T12:00:00Z",
                            exp = "2026-12-13T10:00:00Z",
                        ),
                    ),
            )
        assertFalse(NotificationSpamShield.evaluateNotification(expired, viewerDid = viewerDid, now = now).isSuppressed)

        val ignoredPrefs =
            ModerationPrefs(
                adultContentEnabled = true,
                labels = mapOf("spam" to LabelPreference.IGNORE),
                labelersPrefs = emptyMap(),
                labelers = emptyList(),
                mutedWords = emptyList(),
                hiddenPosts = emptySet(),
            )
        val ignoredSpam =
            notification(
                authorDid = friendDid,
                labels =
                    listOf(
                        LabelValue(
                            value = "spam",
                            src = NotificationSpamShield.BLUESKY_MODERATION_DID,
                            uri = uri,
                            cts = "2026-12-12T12:00:00Z",
                        ),
                    ),
            )
        val ignoredVerdict =
            NotificationSpamShield.evaluateNotification(
                notification = ignoredSpam,
                viewerDid = viewerDid,
                moderationPrefs = ignoredPrefs,
                now = now,
            )
        assertFalse(ignoredVerdict.isSuppressed)
    }

    @Test
    fun v1SelfUriReplyCloakSuppressesEvenIfFollowed() {
        val selfUri = "at://$friendDid/app.bsky.feed.post/self1"
        val notif =
            notification(
                authorDid = friendDid,
                reason = NotificationReason.MENTION,
                slug = "self1",
                isFollowed = true,
                parentUri = selfUri,
                rootUri = selfUri,
            )
        val verdict = NotificationSpamShield.evaluateNotification(notif, viewerDid = viewerDid)
        assertTrue(verdict.isSuppressed)
        assertEquals(NotificationSpamSignal.SelfUriReplyCloak, verdict.signal)
    }

    @Test
    fun v2OwnRepoColdMentionCloakSuppressesUnfollowedStranger() {
        val notif =
            notification(
                authorDid = spammerDid,
                reason = NotificationReason.MENTION,
                slug = "step2",
                isFollowed = false,
                parentUri = "at://$spammerDid/app.bsky.feed.post/step1",
                rootUri = "at://$spammerDid/app.bsky.feed.post/step0",
            )
        val verdict = NotificationSpamShield.evaluateNotification(notif, viewerDid = viewerDid)
        assertTrue(verdict.isSuppressed)
        assertEquals(NotificationSpamSignal.OwnRepoColdMentionCloak, verdict.signal)
    }

    @Test
    fun preservesLegitimateOpSelfThreadsDirectRepliesAndViewerRootedThreads() {
        val followedOpMention =
            notification(
                authorDid = friendDid,
                reason = NotificationReason.MENTION,
                slug = "part2",
                isFollowed = true,
                parentUri = "at://$friendDid/app.bsky.feed.post/part1",
                rootUri = "at://$friendDid/app.bsky.feed.post/part1",
            )
        assertFalse(NotificationSpamShield.evaluateNotification(followedOpMention, viewerDid = viewerDid).isSuppressed)

        val subscribedOpThread =
            notification(
                authorDid = spammerDid,
                reason = NotificationReason.SUBSCRIBED_POST,
                slug = "part2",
                isFollowed = false,
                parentUri = "at://$spammerDid/app.bsky.feed.post/part1",
                rootUri = "at://$spammerDid/app.bsky.feed.post/part1",
            )
        assertFalse(NotificationSpamShield.evaluateNotification(subscribedOpThread, viewerDid = viewerDid).isSuppressed)

        val directReply =
            notification(
                authorDid = spammerDid,
                reason = NotificationReason.REPLY,
                slug = "reply1",
                isFollowed = false,
                parentUri = "at://$viewerDid/app.bsky.feed.post/mine",
                rootUri = "at://$viewerDid/app.bsky.feed.post/mine",
            )
        assertFalse(NotificationSpamShield.evaluateNotification(directReply, viewerDid = viewerDid).isSuppressed)

        val viewerRootedSelfReplyMention =
            notification(
                authorDid = spammerDid,
                reason = NotificationReason.MENTION,
                slug = "followup",
                isFollowed = false,
                parentUri = "at://$spammerDid/app.bsky.feed.post/reply1",
                rootUri = "at://$viewerDid/app.bsky.feed.post/mine",
            )
        assertFalse(NotificationSpamShield.evaluateNotification(viewerRootedSelfReplyMention, viewerDid = viewerDid).isSuppressed)

        val topLevelMention =
            notification(
                authorDid = spammerDid,
                reason = NotificationReason.MENTION,
                slug = "top1",
                isFollowed = false,
                parentUri = null,
            )
        assertFalse(NotificationSpamShield.evaluateNotification(topLevelMention, viewerDid = viewerDid).isSuppressed)
    }

    @Test
    fun socialPushSuppressesCloakedAndSpamLabeledPushesAndAllowsDirectReplies() {
        val selfUri = "at://$spammerDid/app.bsky.feed.post/3self"
        val selfCloakData =
            mapOf(
                "reason" to "mention",
                "actorDid" to spammerDid,
                "eventPath" to "app.bsky.feed.post/3self",
                "subjectUri" to selfUri,
                "threadRootUri" to selfUri,
                "recipientDid" to viewerDid,
            )
        val selfPayload = SocialPushPayload.fromData(selfCloakData)
        assertNotNull(selfPayload)
        assertTrue(SocialNotificationRenderer.shouldSuppressPush(selfCloakData, selfPayload!!))

        val ownRepoData =
            mapOf(
                "reason" to "mention",
                "actorDid" to spammerDid,
                "eventPath" to "app.bsky.feed.post/3step2",
                "replyParentUri" to "at://$spammerDid/app.bsky.feed.post/3step1",
                "threadRootUri" to "at://$spammerDid/app.bsky.feed.post/3step0",
                "recipientDid" to viewerDid,
            )
        val ownRepoPayload = SocialPushPayload.fromData(ownRepoData)
        assertNotNull(ownRepoPayload)
        assertTrue(SocialNotificationRenderer.shouldSuppressPush(ownRepoData, ownRepoPayload!!))

        val labelData =
            mapOf(
                "reason" to "mention",
                "actorDid" to spammerDid,
                "eventPath" to "app.bsky.feed.post/3lbl",
                "labels" to "cloaked-reply",
                "recipientDid" to viewerDid,
            )
        val labelPayload = SocialPushPayload.fromData(labelData)
        assertNotNull(labelPayload)
        assertTrue(SocialNotificationRenderer.shouldSuppressPush(labelData, labelPayload!!))

        val legitReplyData =
            mapOf(
                "reason" to "reply",
                "actorDid" to friendDid,
                "eventPath" to "app.bsky.feed.post/3reply",
                "replyParentUri" to "at://$viewerDid/app.bsky.feed.post/3mine",
                "threadRootUri" to "at://$viewerDid/app.bsky.feed.post/3mine",
                "recipientDid" to viewerDid,
            )
        val legitPayload = SocialPushPayload.fromData(legitReplyData)
        assertNotNull(legitPayload)
        assertFalse(SocialNotificationRenderer.shouldSuppressPush(legitReplyData, legitPayload!!))
    }
}
