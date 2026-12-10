package blue.catbird.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.net.toUri
import blue.catbird.MainActivity

/**
 * Modern AppWidget providing unread notification summary and badge count.
 */
object NotificationGlanceWidget {

    fun buildRemoteViews(
        context: Context,
        unreadCount: Int = 0,
        appWidgetId: Int = 0,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, android.R.layout.simple_list_item_1)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = "https://bsky.app/notifications".toUri()
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        views.setOnClickPendingIntent(android.R.id.text1, pendingIntent)
        val text = if (unreadCount > 0) {
            "$unreadCount unread notifications"
        } else {
            "All caught up"
        }
        views.setTextViewText(android.R.id.text1, text)
        return views
    }

    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager?,
        appWidgetId: Int,
        unreadCount: Int = 0,
    ) {
        val views = buildRemoteViews(context, unreadCount, appWidgetId)
        try {
            appWidgetManager?.updateAppWidget(appWidgetId, views)
        } catch (_: Throwable) {}
    }
}
