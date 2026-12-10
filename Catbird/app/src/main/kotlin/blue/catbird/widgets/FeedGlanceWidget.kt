package blue.catbird.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.net.toUri
import blue.catbird.MainActivity
import blue.catbird.R

/**
 * Modern AppWidget providing timeline feed updates and deep links.
 */
object FeedGlanceWidget {

    fun buildRemoteViews(
        context: Context,
        feedTitles: List<String> = emptyList(),
        appWidgetId: Int = 0,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, android.R.layout.simple_list_item_1)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = "https://bsky.app/feeds".toUri()
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        views.setOnClickPendingIntent(android.R.id.text1, pendingIntent)
        val text = if (feedTitles.isNotEmpty()) {
            feedTitles.first()
        } else {
            "Open Catbird for latest posts"
        }
        views.setTextViewText(android.R.id.text1, text)
        return views
    }

    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager?,
        appWidgetId: Int,
        feedTitles: List<String> = emptyList(),
    ) {
        val views = buildRemoteViews(context, feedTitles, appWidgetId)
        try {
            appWidgetManager?.updateAppWidget(appWidgetId, views)
        } catch (_: Throwable) {}
    }
}
