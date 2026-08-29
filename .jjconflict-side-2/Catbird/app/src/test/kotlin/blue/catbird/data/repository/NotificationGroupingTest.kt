package blue.catbird.data.repository

import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class NotificationGroupingTest {

    private fun notif(
        uri: String = "at://did:plc:author/app.bsky.feed.like/3k",
        reason: NotificationReason = NotificationReason.LIKE,
        reasonSubject: String? = "at://did:plc:me/app.bsky.feed.post/3j",
        did: String = "did:plc:author",
        handle: String = "author.bsky.social",
        indexedAt: Instant = Instant.parse("2026-08-24T12:00:00Z"),
        viewerFollowingUri: String? = null,
        isFollowedByViewer: Boolean = viewerFollowingUri != null,
        starterPackUri: String? = null,
        recordSubjectUri: String? = reasonSubject,
        recordCreatedAt: String? = null,
    ) = AppNotification(
        uri = uri,
        cid = "bafyreib2rx",
        author = NotificationAuthor(
            did = did,
            handle = handle,
            displayName = "User $handle",
            avatarUrl = null,
            isFollowedByViewer = isFollowedByViewer,
            followingUri = viewerFollowingUri,
        ),
        reason = reason,
        reasonSubject = reasonSubject,
        record = null,
        isRead = false,
        indexedAt = indexedAt.toString(),
        starterPackUri = starterPackUri,
        starterPackName = null,
        recordSubjectUri = recordSubjectUri,
        recordCreatedAt = recordCreatedAt,
    )

    @Test
    fun `two likes same subject within 48h group`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val notif1 = notif(uri = "at://did:plc:a/like/1", did = "did:plc:a", indexedAt = t0)
        val notif2 = notif(uri = "at://did:plc:b/like/2", did = "did:plc:b", indexedAt = t0.plus(10, ChronoUnit.HOURS))

        val items = NotificationGrouping.group(listOf(notif1, notif2))
        assertEquals(1, items.size)
        assertEquals(NotificationType.POST_LIKE, items[0].type)
        assertEquals(1, items[0].additional.size)
        assertEquals(2, items[0].authors.size)
    }

    @Test
    fun `likes 49h apart do not group`() {
        val t0 = Instant.parse("2026-08-20T12:00:00Z")
        val notif1 = notif(uri = "at://did:plc:a/like/1", did = "did:plc:a", indexedAt = t0)
        val notif2 = notif(uri = "at://did:plc:b/like/2", did = "did:plc:b", indexedAt = t0.plus(49, ChronoUnit.HOURS))

        val items = NotificationGrouping.group(listOf(notif1, notif2))
        assertEquals(2, items.size)
    }

    @Test
    fun `same author two likes do not group`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val notif1 = notif(uri = "at://did:plc:a/like/1", did = "did:plc:a", indexedAt = t0)
        val notif2 = notif(uri = "at://did:plc:a/like/2", did = "did:plc:a", indexedAt = t0.plus(1, ChronoUnit.HOURS))

        val items = NotificationGrouping.group(listOf(notif1, notif2))
        assertEquals(2, items.size)
    }

    @Test
    fun `same author two subscribed posts DO group`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val notif1 = notif(
            uri = "at://did:plc:a/post/1",
            reason = NotificationReason.SUBSCRIBED_POST,
            reasonSubject = null,
            did = "did:plc:a",
            indexedAt = t0,
        )
        val notif2 = notif(
            uri = "at://did:plc:a/post/2",
            reason = NotificationReason.SUBSCRIBED_POST,
            reasonSubject = null,
            did = "did:plc:a",
            indexedAt = t0.plus(2, ChronoUnit.HOURS),
        )

        val items = NotificationGrouping.group(listOf(notif1, notif2))
        assertEquals(1, items.size)
        assertEquals(NotificationType.SUBSCRIBED_POST, items[0].type)
        assertEquals(1, items[0].additional.size)
    }

    @Test
    fun `follows with different starterPack do not group`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val notif1 = notif(
            uri = "at://did:plc:a/follow/1",
            reason = NotificationReason.FOLLOW,
            reasonSubject = null,
            did = "did:plc:a",
            starterPackUri = "at://did:plc:me/starterpack/sp1",
            indexedAt = t0,
        )
        val notif2 = notif(
            uri = "at://did:plc:b/follow/2",
            reason = NotificationReason.FOLLOW,
            reasonSubject = null,
            did = "did:plc:b",
            starterPackUri = "at://did:plc:me/starterpack/sp2",
            indexedAt = t0.plus(1, ChronoUnit.HOURS),
        )

        val items = NotificationGrouping.group(listOf(notif1, notif2))
        assertEquals(2, items.size)
    }

    @Test
    fun `follow back is never grouped`() {
        val followed = notif(
            uri = "at://did:plc:a/follow/1",
            reason = NotificationReason.FOLLOW,
            reasonSubject = null,
            did = "did:plc:a",
            viewerFollowingUri = "at://did:me/app.bsky.graph.follow/3jt5qlzcl2s2a",
        )
        val stranger = notif(
            uri = "at://did:plc:b/follow/2",
            reason = NotificationReason.FOLLOW,
            reasonSubject = null,
            did = "did:plc:b",
        )
        val items = NotificationGrouping.group(listOf(stranger, followed))
        assertEquals(2, items.size)
        assertTrue(items.all { it.additional.isEmpty() })
    }

    @Test
    fun `unknown reason maps to UNKNOWN and is skipped`() {
        val unknownNotif = notif(
            uri = "at://did:plc:a/custom/1",
            reason = NotificationReason.UNKNOWN,
            did = "did:plc:a",
        )
        val items = NotificationGrouping.group(listOf(unknownNotif))
        assertTrue(items.isEmpty())
    }

    @Test
    fun `feedgen-like splits from post-like`() {
        val feedgenNotif = notif(
            uri = "at://did:plc:a/like/1",
            reason = NotificationReason.LIKE,
            reasonSubject = "at://did:plc:me/app.bsky.feed.generator/my-feed",
            did = "did:plc:a",
        )
        val items = NotificationGrouping.group(listOf(feedgenNotif))
        assertEquals(1, items.size)
        assertEquals(NotificationType.FEEDGEN_LIKE, items[0].type)
        assertEquals("at://did:plc:me/app.bsky.feed.generator/my-feed", items[0].subjectUri)
    }
}
