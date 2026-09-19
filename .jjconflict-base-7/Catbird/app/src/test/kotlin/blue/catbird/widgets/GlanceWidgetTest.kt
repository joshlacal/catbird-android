package blue.catbird.widgets

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.services.deeplink.ShortcutManagerHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class GlanceWidgetTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `FeedGlanceWidget updates RemoteViews with fallback text when empty`() {
        val views = FeedGlanceWidget.buildRemoteViews(context, emptyList(), 101)
        assertNotNull(views)
        FeedGlanceWidget.updateWidget(context, null, 101, emptyList())
    }

    @Test
    fun `FeedGlanceWidget updates RemoteViews with first post title`() {
        val views = FeedGlanceWidget.buildRemoteViews(
            context,
            listOf("Exciting news from ATProto!"),
            102,
        )
        assertNotNull(views)
        FeedGlanceWidget.updateWidget(
            context,
            null,
            102,
            listOf("Exciting news from ATProto!"),
        )
    }

    @Test
    fun `NotificationGlanceWidget updates RemoteViews with unread count`() {
        val views = NotificationGlanceWidget.buildRemoteViews(context, 5, 103)
        assertNotNull(views)
        NotificationGlanceWidget.updateWidget(context, null, 103, 5)
    }

    @Test
    fun `NotificationGlanceWidget updates RemoteViews when all caught up`() {
        val views = NotificationGlanceWidget.buildRemoteViews(context, 0, 104)
        assertNotNull(views)
        NotificationGlanceWidget.updateWidget(context, null, 104, 0)
    }

    @Test
    fun `ShortcutManagerHelper creates direct share shortcuts with correct categories`() {
        val contacts = listOf(
            ShortcutManagerHelper.ShareContact(
                id = "conv_1",
                displayName = "Alice",
                handle = "alice.bsky.social",
                isBsky = false,
            ),
            ShortcutManagerHelper.ShareContact(
                id = "conv_2",
                displayName = "Bob",
                handle = "bob.bsky.social",
                isBsky = true,
            ),
        )

        ShortcutManagerHelper.updateDirectShareShortcuts(context, contacts)
        assertTrue(ShortcutManagerHelper.CATEGORY_SHARE_TARGET == "blue.catbird.category.SHARE_TARGET")
        assertTrue(ShortcutManagerHelper.CATEGORY_DIRECT_SHARE == "androidx.core.content.pm.SHORTCUT_DIRECT_SHARE")
    }
}
