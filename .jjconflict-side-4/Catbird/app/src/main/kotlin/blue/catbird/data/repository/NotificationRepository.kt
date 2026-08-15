package blue.catbird.data.repository

import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationPage
import blue.catbird.domain.model.NotificationReason
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.generated.AppBskyNotificationGetUnreadCountParameters
import blue.catbird.petrel.generated.AppBskyNotificationListNotificationsParameters
import blue.catbird.petrel.generated.AppBskyNotificationUpdateSeenInput
import blue.catbird.petrel.generated.getUnreadCount
import blue.catbird.petrel.generated.listNotifications
import blue.catbird.petrel.generated.updateSeen
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

interface NotificationRepository {
  suspend fun getNotifications(cursor: String? = null, limit: Int = 50): Result<NotificationPage>
  suspend fun getUnreadCount(): Result<Int>
  suspend fun markAllSeen(): Result<Unit>
}

@Singleton
class NotificationRepositoryImpl @Inject constructor(
  private val atProtoClient: ATProtoClient,
) : NotificationRepository {

  override suspend fun getNotifications(cursor: String?, limit: Int): Result<NotificationPage> =
    runCatching {
      val params = AppBskyNotificationListNotificationsParameters(
        limit = limit.coerceIn(1, 100),
        cursor = cursor,
      )
      val response = atProtoClient.app.bsky.notification.listNotifications(params)
      val output = response.data
        ?: throw IllegalStateException("Empty notification response (HTTP ${response.responseCode})")

      val notifications = output.notifications.map { n ->
        AppNotification(
          uri = n.uri.value,
          cid = n.cid.value,
          author = NotificationAuthor(
            did = n.author.did.toString(),
            handle = n.author.handle.value,
            displayName = n.author.displayName,
            avatarUrl = n.author.avatar?.toString(),
          ),
          reason = NotificationReason.fromString(n.reason),
          reasonSubject = n.reasonSubject?.value,
          record = extractRecordText(n.record as? kotlinx.serialization.json.JsonElement),
          isRead = n.isRead,
          indexedAt = n.indexedAt.value,
        )
      }

      NotificationPage(
        notifications = notifications,
        cursor = output.cursor,
        hasMore = output.cursor != null,
      )
    }.onFailure { Timber.e(it, "Failed to fetch notifications") }

  override suspend fun getUnreadCount(): Result<Int> =
    runCatching {
      val params = AppBskyNotificationGetUnreadCountParameters()
      val response = atProtoClient.app.bsky.notification.getUnreadCount(params)
      response.data?.count
        ?: throw IllegalStateException("Empty unread count response (HTTP ${response.responseCode})")
    }.onFailure { Timber.e(it, "Failed to get unread count") }

  override suspend fun markAllSeen(): Result<Unit> =
    runCatching {
      val now = Instant.now()
        .atOffset(ZoneOffset.UTC)
        .format(DateTimeFormatter.ISO_INSTANT)
      val input = AppBskyNotificationUpdateSeenInput(
        seenAt = ATProtocolDate(now),
      )
      atProtoClient.app.bsky.notification.updateSeen(input)
      Unit
    }.onFailure { Timber.e(it, "Failed to mark notifications as seen") }

  /**
   * Best-effort extraction of text from the notification record.
   * Returns the text field of a post/reply/mention record, or null.
   */
  private fun extractRecordText(element: kotlinx.serialization.json.JsonElement?): String? {
    if (element == null) return null
    return try {
      val obj = element.jsonObject
      obj["text"]?.jsonPrimitive?.contentOrNull
    } catch (_: Exception) {
      null
    }
  }
}
