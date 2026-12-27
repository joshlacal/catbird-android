package blue.catbird.widgets

import android.content.Context
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.data.local.entities.CachedPostEntity
import blue.catbird.domain.model.AppNotification
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationReason
import blue.catbird.domain.model.NotificationType
import blue.catbird.widgets.WidgetSnapshotStore.toFeedWidgetPost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class GlanceWidgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `FeedGlanceWidget inflates custom layout with fallback text when empty`() {
        val views = FeedGlanceWidget.buildRemoteViews(context, emptyList<FeedWidgetPost>(), 101)
        assertNotNull(views)
        assertEquals(R.layout.widget_feed, views.layoutId)

        val inflated = views.apply(context, FrameLayout(context))
        val emptyView = inflated.findViewById<TextView>(R.id.widget_feed_empty)
        assertEquals(View.VISIBLE, emptyView.visibility)
        assertEquals("Open Catbird for latest posts", emptyView.text.toString())
        assertEquals(View.GONE, inflated.findViewById<View>(R.id.widget_feed_item_1).visibility)

        FeedGlanceWidget.updateWidget(context, null, 101, emptyList<String>())
    }

    @Test
    fun `FeedGlanceWidget renders cached Room posts and respects maxItems`() {
        val now = Instant.parse("2026-12-27T10:00:00Z")
        val posts =
            listOf(
                cachedPost("1", "alice.bsky.social", "Alice", "First cached post", "2026-12-27T09:50:00Z"),
                cachedPost("2", "bob.bsky.social", null, "Second cached post", "2026-12-27T08:00:00Z"),
                cachedPost("3", "carol.bsky.social", "Carol", "", "2026-12-25T10:00:00Z", embedJson = "{}"),
            ).map { it.toFeedWidgetPost(now) }

        val views = FeedGlanceWidget.buildRemoteViews(context, posts, 102, maxItems = 2)
        val inflated = views.apply(context, FrameLayout(context))

        assertEquals(View.GONE, inflated.findViewById<View>(R.id.widget_feed_empty).visibility)
        assertEquals(View.VISIBLE, inflated.findViewById<View>(R.id.widget_feed_item_1).visibility)
        assertEquals(View.VISIBLE, inflated.findViewById<View>(R.id.widget_feed_item_2).visibility)
        assertEquals(View.GONE, inflated.findViewById<View>(R.id.widget_feed_item_3).visibility)

        assertEquals("Alice · 10m", inflated.findViewById<TextView>(R.id.widget_feed_item_1_author).text.toString())
        assertEquals("First cached post", inflated.findViewById<TextView>(R.id.widget_feed_item_1_text).text.toString())
        assertEquals("@bob.bsky.social · 2h", inflated.findViewById<TextView>(R.id.widget_feed_item_2_author).text.toString())
        assertEquals("Media post", posts[2].text)
    }

    @Test
    fun `FeedGlanceWidget hides cached posts when signed out`() {
        val posts = listOf(FeedWidgetPost("Alice", "Private cached post", "at://did:plc:1/app.bsky.feed.post/1"))
        val views = FeedGlanceWidget.buildRemoteViews(context, posts, 105, signedOut = true)
        val inflated = views.apply(context, FrameLayout(context))

        val emptyView = inflated.findViewById<TextView>(R.id.widget_feed_empty)
        assertEquals(View.VISIBLE, emptyView.visibility)
        assertEquals("Sign in to see your timeline", emptyView.text.toString())
        assertEquals(View.GONE, inflated.findViewById<View>(R.id.widget_feed_item_1).visibility)
    }

    @Test
    fun `NotificationGlanceWidget displays badge count and summary`() {
        val summary =
            NotificationWidgetSummary(
                unreadCount = 5,
                summaryText = "Alice +2 liked your post",
                badgeText = "5",
            )
        val views = NotificationGlanceWidget.buildRemoteViews(context, summary, 103)
        assertEquals(R.layout.widget_notification, views.layoutId)

        val inflated = views.apply(context, FrameLayout(context))
        val badge = inflated.findViewById<TextView>(R.id.widget_notif_badge)
        assertEquals(View.VISIBLE, badge.visibility)
        assertEquals("5", badge.text.toString())
        assertEquals("5 unread notifications", inflated.findViewById<TextView>(R.id.widget_notif_count_text).text.toString())
        assertEquals("Alice +2 liked your post", inflated.findViewById<TextView>(R.id.widget_notif_summary).text.toString())

        NotificationGlanceWidget.updateWidget(context, null, 103, summary)
    }

    @Test
    fun `NotificationGlanceWidget hides badge when all caught up and caps at 30+`() {
        val emptyViews = NotificationGlanceWidget.buildRemoteViews(context, 0, 104)
        val emptyInflated = emptyViews.apply(context, FrameLayout(context))
        assertEquals(View.GONE, emptyInflated.findViewById<View>(R.id.widget_notif_badge).visibility)
        assertEquals("All caught up", emptyInflated.findViewById<TextView>(R.id.widget_notif_count_text).text.toString())

        val cappedViews = NotificationGlanceWidget.buildRemoteViews(context, 42, 106)
        val cappedInflated = cappedViews.apply(context, FrameLayout(context))
        assertEquals("30+", cappedInflated.findViewById<TextView>(R.id.widget_notif_badge).text.toString())
        assertEquals("30+ unread notifications", cappedInflated.findViewById<TextView>(R.id.widget_notif_count_text).text.toString())
    }

    @Test
    fun `WidgetSnapshotStore isolates cached notifications per account`() {
        WidgetSnapshotStore.clearNotifications(context)
        val summary = NotificationWidgetSummary(unreadCount = 4, summaryText = "Alice followed you", badgeText = "4", updatedAtMs = 99L)
        WidgetSnapshotStore.writeNotifications(context, "did:plc:alice", summary)

        assertEquals(summary, WidgetSnapshotStore.readNotifications(context, "did:plc:alice"))
        assertNull(WidgetSnapshotStore.readNotifications(context, "did:plc:bob"))
    }

    @Test
    fun `WidgetSnapshotStore formats notification summary and responsive heights`() {
        val author = NotificationAuthor(did = "did:plc:a", handle = "alice.bsky.social", displayName = "Alice", avatarUrl = null)
        val other = NotificationAuthor(did = "did:plc:b", handle = "bob.bsky.social", displayName = "Bob", avatarUrl = null)
        val item =
            NotificationItem(
                key = "k1",
                type = NotificationType.POST_LIKE,
                primary =
                    AppNotification(
                        uri = "at://1",
                        cid = "c1",
                        author = author,
                        reason = NotificationReason.LIKE,
                        reasonSubject = null,
                        record = null,
                        isRead = false,
                        indexedAt = "2026-12-27T09:00:00Z",
                    ),
                additional =
                    listOf(
                        AppNotification(
                            uri = "at://2",
                            cid = "c2",
                            author = other,
                            reason = NotificationReason.LIKE,
                            reasonSubject = null,
                            record = null,
                            isRead = false,
                            indexedAt = "2026-12-27T09:01:00Z",
                        ),
                    ),
            )
        assertEquals("Alice +1 liked your post", WidgetSnapshotStore.formatNotificationSummary(listOf(item)))
        assertEquals(1, WidgetSnapshotStore.maxFeedItemsForMinHeightDp(110))
        assertEquals(2, WidgetSnapshotStore.maxFeedItemsForMinHeightDp(160))
        assertEquals(3, WidgetSnapshotStore.maxFeedItemsForMinHeightDp(240))
    }

    @Test
    fun `WidgetThemeTokens distinguishes dynamic API 31+ from API 26 fallback`() {
        val dynamicTokens = WidgetThemeTokens.resolve(context, sdkInt = Build.VERSION_CODES.S)
        val fallbackLight = WidgetThemeTokens.resolve(context, sdkInt = Build.VERSION_CODES.O)
        val fallbackDark = WidgetThemeTokens.resolveFallback(isDark = true)

        assertTrue(dynamicTokens.isDynamic)
        assertEquals(false, fallbackLight.isDynamic)
        assertNotEquals(fallbackLight.textPrimary, fallbackDark.textPrimary)
    }

    private fun cachedPost(
        id: String,
        handle: String,
        displayName: String?,
        text: String,
        indexedAt: String,
        embedJson: String? = null,
    ): CachedPostEntity =
        CachedPostEntity(
            feedKey = "timeline",
            ownerDid = "did:plc:owner",
            uri = "at://did:plc:$id/app.bsky.feed.post/$id",
            cid = "cid-$id",
            position = id.toInt(),
            authorDid = "did:plc:$id",
            authorHandle = handle,
            authorDisplayName = displayName,
            authorAvatarUrl = null,
            text = text,
            indexedAt = indexedAt,
            replyCount = 0,
            repostCount = 0,
            likeCount = 0,
            quoteCount = 0,
            isLiked = false,
            isReposted = false,
            isBookmarked = false,
            likeUri = null,
            repostUri = null,
            embedJson = embedJson,
            labelsJson = "[]",
            reasonJson = null,
            replyJson = null,
            parentPostJson = null,
            rootPostJson = null,
            createdAt = indexedAt,
        )
}
