package blue.catbird.data.repository

import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import kotlin.system.measureNanoTime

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
        author =
            NotificationAuthor(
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
        val notif1 =
            notif(
                uri = "at://did:plc:a/post/1",
                reason = NotificationReason.SUBSCRIBED_POST,
                reasonSubject = null,
                did = "did:plc:a",
                indexedAt = t0,
            )
        val notif2 =
            notif(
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
        val notif1 =
            notif(
                uri = "at://did:plc:a/follow/1",
                reason = NotificationReason.FOLLOW,
                reasonSubject = null,
                did = "did:plc:a",
                starterPackUri = "at://did:plc:me/starterpack/sp1",
                indexedAt = t0,
            )
        val notif2 =
            notif(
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
        val followed =
            notif(
                uri = "at://did:plc:a/follow/1",
                reason = NotificationReason.FOLLOW,
                reasonSubject = null,
                did = "did:plc:a",
                viewerFollowingUri = "at://did:me/app.bsky.graph.follow/3jt5qlzcl2s2a",
            )
        val stranger =
            notif(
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
        val unknownNotif =
            notif(
                uri = "at://did:plc:a/custom/1",
                reason = NotificationReason.UNKNOWN,
                did = "did:plc:a",
            )
        val items = NotificationGrouping.group(listOf(unknownNotif))
        assertTrue(items.isEmpty())
    }

    @Test
    fun `feedgen-like splits from post-like`() {
        val feedgenNotif =
            notif(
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

    @Test
    fun `non-groupable reasons never group`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val nonGroupableReasons =
            listOf(
                NotificationReason.REPLY,
                NotificationReason.MENTION,
                NotificationReason.QUOTE,
                NotificationReason.STARTERPACK_JOINED,
                NotificationReason.VERIFIED,
                NotificationReason.UNVERIFIED,
            )

        for (reason in nonGroupableReasons) {
            val first =
                notif(
                    uri = "at://did:plc:a/${reason.apiValue}/1",
                    reason = reason,
                    reasonSubject = "at://did:plc:me/app.bsky.feed.post/shared",
                    did = "did:plc:a",
                    indexedAt = t0,
                )
            val second =
                notif(
                    uri = "at://did:plc:b/${reason.apiValue}/2",
                    reason = reason,
                    reasonSubject = "at://did:plc:me/app.bsky.feed.post/shared",
                    did = "did:plc:b",
                    indexedAt = t0.plus(1, ChronoUnit.HOURS),
                )

            val items = NotificationGrouping.group(listOf(first, second))
            assertEquals("Expected ${reason.name} not to group", 2, items.size)
            assertTrue(items.all { it.additional.isEmpty() })
        }
    }

    @Test
    fun `follow backs never group in any order`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val followedA =
            notif(
                uri = "at://did:plc:a/follow/1",
                reason = NotificationReason.FOLLOW,
                reasonSubject = null,
                did = "did:plc:a",
                viewerFollowingUri = "at://did:me/app.bsky.graph.follow/3jt5qlzcl2s2a",
                indexedAt = t0,
            )
        val followedB =
            notif(
                uri = "at://did:plc:b/follow/2",
                reason = NotificationReason.FOLLOW,
                reasonSubject = null,
                did = "did:plc:b",
                viewerFollowingUri = "at://did:me/app.bsky.graph.follow/3jt5qlzcl2s2b",
                indexedAt = t0.plus(1, ChronoUnit.HOURS),
            )
        val stranger =
            notif(
                uri = "at://did:plc:c/follow/3",
                reason = NotificationReason.FOLLOW,
                reasonSubject = null,
                did = "did:plc:c",
                indexedAt = t0.plus(2, ChronoUnit.HOURS),
            )

        val items = NotificationGrouping.group(listOf(followedA, stranger, followedB))
        assertEquals(3, items.size)
        assertTrue(items.all { it.additional.isEmpty() })
        assertTrue(items[0].isFollowBack)
        assertFalse(items[1].isFollowBack)
        assertTrue(items[2].isFollowBack)
    }

    @Test
    fun `multiple time windows per subject create separate groups`() {
        val t0 = Instant.parse("2026-08-20T12:00:00Z")
        val a = notif(uri = "at://did:plc:a/like/1", did = "did:plc:a", indexedAt = t0)
        val b = notif(uri = "at://did:plc:b/like/2", did = "did:plc:b", indexedAt = t0.plus(60, ChronoUnit.HOURS))
        val c = notif(uri = "at://did:plc:c/like/3", did = "did:plc:c", indexedAt = t0.plus(70, ChronoUnit.HOURS))
        val d = notif(uri = "at://did:plc:d/like/4", did = "did:plc:d", indexedAt = t0.plus(10, ChronoUnit.HOURS))

        val items = NotificationGrouping.group(listOf(a, b, c, d))
        assertEquals(2, items.size)
        assertEquals(a.uri, items[0].primary.uri)
        assertEquals(listOf(d.uri), items[0].additional.map { it.uri })
        assertEquals(b.uri, items[1].primary.uri)
        assertEquals(listOf(c.uri), items[1].additional.map { it.uri })
    }

    @Test
    fun `repeated authors split groups and new authors join first eligible group`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val a1 = notif(uri = "at://did:plc:a/like/1", did = "did:plc:a", indexedAt = t0)
        val a2 = notif(uri = "at://did:plc:a/like/2", did = "did:plc:a", indexedAt = t0.plus(1, ChronoUnit.HOURS))
        val b1 = notif(uri = "at://did:plc:b/like/3", did = "did:plc:b", indexedAt = t0.plus(2, ChronoUnit.HOURS))

        val items = NotificationGrouping.group(listOf(a1, a2, b1))
        assertEquals(2, items.size)
        assertEquals(a1.uri, items[0].primary.uri)
        assertEquals(listOf(b1.uri), items[0].additional.map { it.uri })
        assertEquals(a2.uri, items[1].primary.uri)
        assertTrue(items[1].additional.isEmpty())
    }

    @Test
    fun `invalid timestamps fall back to Instant EPOCH and cache parsed instant`() {
        val invalid1 =
            notif(uri = "at://did:plc:a/like/1", did = "did:plc:a")
                .copy(indexedAt = "not-a-timestamp")
        val invalid2 =
            notif(uri = "at://did:plc:b/like/2", did = "did:plc:b")
                .copy(indexedAt = "")
        val valid = notif(uri = "at://did:plc:c/like/3", did = "did:plc:c")

        assertEquals(Instant.EPOCH, invalid1.indexedAtInstant)
        assertSame(invalid1.indexedAtInstant, invalid1.indexedAtInstant)
        assertEquals(Instant.EPOCH, invalid2.indexedAtInstant)
        assertSame(valid.indexedAtInstant, valid.indexedAtInstant)

        val items = NotificationGrouping.group(listOf(invalid1, invalid2))
        assertEquals(1, items.size)
        assertEquals(1, items[0].additional.size)
    }

    @Test
    fun `authors list identity is cached for single and grouped items`() {
        val t0 = Instant.parse("2026-08-24T12:00:00Z")
        val single = notif(uri = "at://did:plc:a/like/1", did = "did:plc:a", indexedAt = t0)
        val singleItem = NotificationGrouping.group(listOf(single)).single()
        val singleAuthorsFirst = singleItem.authors
        val singleAuthorsSecond = singleItem.authors
        assertSame(singleAuthorsFirst, singleAuthorsSecond)
        assertEquals(listOf("did:plc:a"), singleAuthorsFirst.map { it.did })

        val sub1 =
            notif(
                uri = "at://did:plc:a/post/1",
                reason = NotificationReason.SUBSCRIBED_POST,
                reasonSubject = null,
                did = "did:plc:a",
                indexedAt = t0,
            )
        val sub2 =
            notif(
                uri = "at://did:plc:a/post/2",
                reason = NotificationReason.SUBSCRIBED_POST,
                reasonSubject = null,
                did = "did:plc:a",
                indexedAt = t0.plus(1, ChronoUnit.HOURS),
            )
        val groupedSubItem = NotificationGrouping.group(listOf(sub1, sub2)).single()
        val subAuthorsFirst = groupedSubItem.authors
        val subAuthorsSecond = groupedSubItem.authors
        assertSame(subAuthorsFirst, subAuthorsSecond)
        assertEquals(listOf("did:plc:a"), subAuthorsFirst.map { it.did })
    }

    @Test
    fun `grouping matches reference linear scan and benchmarks 100-item pages and 15-page chain`() {
        val distinctPage = generateSyntheticPage(seed = 1001L, count = 100, distinctHeavy = true)
        val mixedPage = generateSyntheticPage(seed = 2002L, count = 100, distinctHeavy = false)
        val fifteenPageChain =
            List(15) { pageIdx ->
                generateSyntheticPage(
                    seed = 3000L + pageIdx,
                    count = 100,
                    distinctHeavy = pageIdx % 2 == 0,
                )
            }

        assertEquals(referenceLinearGroup(distinctPage), NotificationGrouping.group(distinctPage))
        assertEquals(referenceLinearGroup(mixedPage), NotificationGrouping.group(mixedPage))
        fifteenPageChain.forEach { page ->
            assertEquals(referenceLinearGroup(page), NotificationGrouping.group(page))
        }

        repeat(20) {
            NotificationGrouping.group(distinctPage)
            referenceLinearGroup(distinctPage)
        }

        val pageIterations = 50
        val linearPageMs =
            measureNanoTime { repeat(pageIterations) { referenceLinearGroup(distinctPage) } } / 1_000_000.0
        val bucketPageMs =
            measureNanoTime { repeat(pageIterations) { NotificationGrouping.group(distinctPage) } } / 1_000_000.0

        val chainIterations = 10
        val linearChainMs =
            measureNanoTime {
                repeat(chainIterations) { fifteenPageChain.forEach { referenceLinearGroup(it) } }
            } / 1_000_000.0
        val bucketChainMs =
            measureNanoTime {
                repeat(chainIterations) { fifteenPageChain.forEach { NotificationGrouping.group(it) } }
            } / 1_000_000.0

        println(
            "NotificationGrouping benchmark (100-item page x$pageIterations): " +
                "referenceLinear=${linearPageMs}ms, NotificationGrouping.group=${bucketPageMs}ms",
        )
        println(
            "NotificationGrouping benchmark (15-page chain x$chainIterations): " +
                "referenceLinear=${linearChainMs}ms, NotificationGrouping.group=${bucketChainMs}ms",
        )
    }

    private fun generateSyntheticPage(
        seed: Long,
        count: Int,
        distinctHeavy: Boolean,
    ): List<AppNotification> {
        val rng = Random(seed)
        val baseTime = Instant.parse("2026-08-24T12:00:00Z")
        val reasons = NotificationReason.entries.toTypedArray()
        val subjectPoolSize = if (distinctHeavy) count else 12
        val authorPoolSize = if (distinctHeavy) count else 20

        return List(count) { idx ->
            val reason = reasons[rng.nextInt(reasons.size)]
            val subjectId = if (distinctHeavy) idx else rng.nextInt(subjectPoolSize)
            val authorId = rng.nextInt(authorPoolSize)
            val hoursOffset = rng.nextLong(0L, 120L)
            val isFollow = reason == NotificationReason.FOLLOW
            val isFollowedByViewer = isFollow && rng.nextInt(4) == 0
            val starterPackUri =
                if (isFollow && rng.nextBoolean()) {
                    "at://did:plc:me/app.bsky.graph.starterpack/sp${rng.nextInt(3)}"
                } else {
                    null
                }
            val reasonSubject =
                when {
                    isFollow -> null
                    reason == NotificationReason.LIKE && rng.nextInt(5) == 0 ->
                        "at://did:plc:me/app.bsky.feed.generator/feed-$subjectId"
                    else -> "at://did:plc:me/app.bsky.feed.post/post-$subjectId"
                }
            val baseNotif =
                notif(
                    uri = "at://did:plc:u$authorId/${reason.apiValue}/$seed-$idx",
                    reason = reason,
                    reasonSubject = reasonSubject,
                    did = "did:plc:u$authorId",
                    handle = "u$authorId.bsky.social",
                    indexedAt = baseTime.minus(hoursOffset, ChronoUnit.HOURS),
                    viewerFollowingUri =
                        if (isFollowedByViewer) {
                            "at://did:me/app.bsky.graph.follow/3jt5qlzcl2s2a"
                        } else {
                            null
                        },
                    isFollowedByViewer = isFollowedByViewer,
                    starterPackUri = starterPackUri,
                )
            if (idx % 37 == 0) baseNotif.copy(indexedAt = "invalid-timestamp") else baseNotif
        }
    }

    private fun referenceCanGroup(
        head: AppNotification,
        cand: AppNotification,
    ): Boolean {
        val groupable =
            setOf(
                NotificationReason.LIKE,
                NotificationReason.REPOST,
                NotificationReason.FOLLOW,
                NotificationReason.LIKE_VIA_REPOST,
                NotificationReason.REPOST_VIA_REPOST,
                NotificationReason.SUBSCRIBED_POST,
            )
        val headInstant = runCatching { Instant.parse(head.indexedAt) }.getOrDefault(Instant.EPOCH)
        val candInstant = runCatching { Instant.parse(cand.indexedAt) }.getOrDefault(Instant.EPOCH)
        val withinWindow = Duration.between(headInstant, candInstant).abs() < Duration.ofHours(48)
        val starterPackMatches =
            cand.reason != NotificationReason.FOLLOW || cand.starterPackUri == head.starterPackUri
        val authorAllowed =
            cand.author.did != head.author.did || cand.reason == NotificationReason.SUBSCRIBED_POST
        val notFollowBack =
            cand.reason != NotificationReason.FOLLOW ||
                (!cand.author.isFollowedByViewer && !head.author.isFollowedByViewer)

        return cand.reason in groupable &&
            cand.reason == head.reason &&
            cand.reasonSubject == head.reasonSubject &&
            withinWindow &&
            starterPackMatches &&
            authorAllowed &&
            notFollowBack
    }

    private fun referenceLinearGroup(notifs: List<AppNotification>): List<NotificationItem> {
        class RefGroup(
            val primary: AppNotification,
            val type: NotificationType,
            val subjectUri: String?,
            val subjectStarterPackName: String?,
            val isFollowBack: Boolean,
            val additional: MutableList<AppNotification> = mutableListOf(),
        )

        val groups = mutableListOf<RefGroup>()
        for (notif in notifs) {
            val type = NotificationGrouping.toKnownType(notif)
            if (type == NotificationType.UNKNOWN) continue

            val matchingGroup = groups.firstOrNull { referenceCanGroup(it.primary, notif) }
            if (matchingGroup != null) {
                matchingGroup.additional.add(notif)
            } else {
                groups.add(
                    RefGroup(
                        primary = notif,
                        type = type,
                        subjectUri = NotificationGrouping.getSubjectUri(type, notif),
                        subjectStarterPackName = notif.starterPackName,
                        isFollowBack = NotificationGrouping.isFollowBack(notif),
                    ),
                )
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
}
