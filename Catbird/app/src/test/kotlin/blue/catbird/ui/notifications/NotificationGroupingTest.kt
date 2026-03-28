package blue.catbird.ui.notifications

import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the notification grouping logic in [NotificationsViewModel.Companion.groupNotifications].
 */
class NotificationGroupingTest {

  private fun makeNotification(
    reason: NotificationReason,
    authorDid: String = "did:plc:alice",
    authorHandle: String = "alice.bsky.social",
    reasonSubject: String? = "at://did:plc:me/app.bsky.feed.post/abc123",
    isRead: Boolean = false,
    indexedAt: String = "2024-01-01T00:00:00.000Z",
  ) = AppNotification(
    uri = "at://did:plc:$authorDid/app.bsky.feed.like/$authorDid",
    cid = "cid-$authorDid",
    author = NotificationAuthor(
      did = authorDid,
      handle = authorHandle,
      displayName = authorHandle.substringBefore('.'),
      avatarUrl = null,
    ),
    reason = reason,
    reasonSubject = reasonSubject,
    record = null,
    isRead = isRead,
    indexedAt = indexedAt,
  )

  @Test
  fun `empty list returns empty groups`() {
    val result = NotificationsViewModel.groupNotifications(emptyList())
    assertTrue(result.isEmpty())
  }

  @Test
  fun `single notification produces single group`() {
    val notifications = listOf(makeNotification(NotificationReason.LIKE))
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(1, groups.size)
    assertEquals(1, groups[0].count)
    assertEquals(NotificationReason.LIKE, groups[0].reason)
  }

  @Test
  fun `consecutive same-reason same-subject are grouped`() {
    val subject = "at://did:plc:me/app.bsky.feed.post/abc123"
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:alice", reasonSubject = subject),
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:bob", reasonSubject = subject),
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:carol", reasonSubject = subject),
    )
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(1, groups.size)
    assertEquals(3, groups[0].count)
    assertEquals(3, groups[0].authors.size)
  }

  @Test
  fun `different reasons are not grouped`() {
    val subject = "at://did:plc:me/app.bsky.feed.post/abc123"
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, reasonSubject = subject),
      makeNotification(NotificationReason.REPOST, reasonSubject = subject),
    )
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(2, groups.size)
  }

  @Test
  fun `different subjects are not grouped`() {
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, reasonSubject = "at://post1"),
      makeNotification(NotificationReason.LIKE, reasonSubject = "at://post2"),
    )
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(2, groups.size)
  }

  @Test
  fun `follows with null subject are grouped together`() {
    val notifications = listOf(
      makeNotification(NotificationReason.FOLLOW, authorDid = "did:plc:a", reasonSubject = null),
      makeNotification(NotificationReason.FOLLOW, authorDid = "did:plc:b", reasonSubject = null),
      makeNotification(NotificationReason.FOLLOW, authorDid = "did:plc:c", reasonSubject = null),
    )
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(1, groups.size)
    assertEquals(3, groups[0].count)
    assertEquals(NotificationReason.FOLLOW, groups[0].reason)
  }

  @Test
  fun `duplicate authors in group are deduplicated`() {
    val subject = "at://post1"
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:alice", reasonSubject = subject),
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:alice", reasonSubject = subject),
    )
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(1, groups.size)
    assertEquals(2, groups[0].count)
    assertEquals(1, groups[0].authors.size)
  }

  @Test
  fun `mentions filter returns only mentions and replies`() {
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, reasonSubject = "at://post1"),
      makeNotification(NotificationReason.MENTION, reasonSubject = "at://post2"),
      makeNotification(NotificationReason.REPLY, reasonSubject = "at://post3"),
      makeNotification(NotificationReason.FOLLOW, reasonSubject = null),
    )
    val groups = NotificationsViewModel.groupNotifications(
      notifications, NotificationFilter.MENTIONS
    )
    assertEquals(2, groups.size)
    assertTrue(groups.all {
      it.reason == NotificationReason.MENTION || it.reason == NotificationReason.REPLY
    })
  }

  @Test
  fun `follows filter returns only follows`() {
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, reasonSubject = "at://post1"),
      makeNotification(NotificationReason.FOLLOW, authorDid = "did:plc:a", reasonSubject = null),
      makeNotification(NotificationReason.FOLLOW, authorDid = "did:plc:b", reasonSubject = null),
    )
    val groups = NotificationsViewModel.groupNotifications(
      notifications, NotificationFilter.FOLLOWS
    )
    assertEquals(1, groups.size)
    assertEquals(NotificationReason.FOLLOW, groups[0].reason)
  }

  @Test
  fun `group isRead is true only when all notifications are read`() {
    val subject = "at://post1"
    val notifications = listOf(
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:a", reasonSubject = subject, isRead = true),
      makeNotification(NotificationReason.LIKE, authorDid = "did:plc:b", reasonSubject = subject, isRead = false),
    )
    val groups = NotificationsViewModel.groupNotifications(notifications)
    assertEquals(1, groups.size)
    assertEquals(false, groups[0].isRead)
  }

  @Test
  fun `NotificationReason fromString parses all known values`() {
    assertEquals(NotificationReason.LIKE, NotificationReason.fromString("like"))
    assertEquals(NotificationReason.REPOST, NotificationReason.fromString("repost"))
    assertEquals(NotificationReason.FOLLOW, NotificationReason.fromString("follow"))
    assertEquals(NotificationReason.MENTION, NotificationReason.fromString("mention"))
    assertEquals(NotificationReason.REPLY, NotificationReason.fromString("reply"))
    assertEquals(NotificationReason.QUOTE, NotificationReason.fromString("quote"))
    assertEquals(
      NotificationReason.STARTERPACK_JOINED,
      NotificationReason.fromString("starterpack-joined"),
    )
  }

  @Test
  fun `NotificationReason fromString falls back to LIKE for unknown`() {
    assertEquals(NotificationReason.LIKE, NotificationReason.fromString("unknown-reason"))
  }
}
