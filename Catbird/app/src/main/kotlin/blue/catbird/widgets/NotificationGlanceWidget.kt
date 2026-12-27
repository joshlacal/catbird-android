package blue.catbird.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.net.toUri
import blue.catbird.MainActivity
import blue.catbird.R

/**
 * Material You AppWidget displaying unread notification count, latest summary,
 * refresh action, and quick-compose shortcut.
 */
object NotificationGlanceWidget {
    const val ACTION_REFRESH = "blue.catbird.widgets.ACTION_REFRESH_NOTIFICATIONS"

    private const val REQUEST_CODE_STRIDE = 10
    private const val REQUEST_OFFSET_NOTIFICATIONS = 0
    private const val REQUEST_OFFSET_COMPOSE = 1
    private const val REQUEST_OFFSET_REFRESH = 2

    fun buildRemoteViews(
        context: Context,
        unreadCount: Int = 0,
        appWidgetId: Int = 0,
    ): RemoteViews {
        val clampedCount = unreadCount.coerceAtLeast(0)
        val summary =
            NotificationWidgetSummary(
                unreadCount = clampedCount,
                summaryText = if (clampedCount > 0) "Tap to open notifications" else "No new notifications",
                badgeText = WidgetSnapshotStore.formatBadgeCount(clampedCount),
            )
        return buildRemoteViews(context, summary, appWidgetId)
    }

    fun buildRemoteViews(
        context: Context,
        summary: NotificationWidgetSummary,
        appWidgetId: Int = 0,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_notification)
        val tokens = WidgetThemeTokens.resolve(context)

        applyTheme(views, tokens)
        bindActions(context, views, appWidgetId)
        bindSummary(views, summary)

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
        } catch (_: Throwable) {
        }
    }

    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager?,
        appWidgetId: Int,
        summary: NotificationWidgetSummary,
    ) {
        val views = buildRemoteViews(context, summary, appWidgetId)
        try {
            appWidgetManager?.updateAppWidget(appWidgetId, views)
        } catch (_: Throwable) {
        }
    }

    private fun applyTheme(
        views: RemoteViews,
        tokens: WidgetThemeTokens,
    ) {
        views.setTextColor(R.id.widget_notif_title, tokens.textPrimary)
        views.setTextColor(R.id.widget_notif_count_text, tokens.textPrimary)
        views.setTextColor(R.id.widget_notif_summary, tokens.textSecondary)
        views.setTextColor(R.id.widget_notif_badge, tokens.onAccent)
        views.setTextColor(R.id.widget_notif_compose_label, tokens.onAccent)
        views.setInt(R.id.widget_notif_icon, "setColorFilter", tokens.accent)
        views.setInt(R.id.widget_notif_refresh, "setColorFilter", tokens.tonalContent)
        views.setInt(R.id.widget_notif_compose_icon, "setColorFilter", tokens.onAccent)
    }

    private fun bindActions(
        context: Context,
        views: RemoteViews,
        appWidgetId: Int,
    ) {
        val baseCode = appWidgetId * REQUEST_CODE_STRIDE

        val notificationsIntent = deepLinkIntent(context, WidgetSnapshotStore.NOTIFICATIONS_DEEP_LINK)
        val notificationsPi =
            PendingIntent.getActivity(
                context,
                baseCode + REQUEST_OFFSET_NOTIFICATIONS,
                notificationsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        views.setOnClickPendingIntent(R.id.widget_notif_header, notificationsPi)
        views.setOnClickPendingIntent(R.id.widget_notif_card, notificationsPi)

        val composeIntent = deepLinkIntent(context, WidgetSnapshotStore.COMPOSE_DEEP_LINK)
        val composePi =
            PendingIntent.getActivity(
                context,
                baseCode + REQUEST_OFFSET_COMPOSE,
                composeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        views.setOnClickPendingIntent(R.id.widget_notif_compose, composePi)

        val refreshIntent =
            Intent(context, NotificationGlanceWidgetReceiver::class.java).apply {
                action = ACTION_REFRESH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
        val refreshPi =
            PendingIntent.getBroadcast(
                context,
                baseCode + REQUEST_OFFSET_REFRESH,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        views.setOnClickPendingIntent(R.id.widget_notif_refresh, refreshPi)
    }

    private fun bindSummary(
        views: RemoteViews,
        summary: NotificationWidgetSummary,
    ) {
        val count = summary.unreadCount.coerceAtLeast(0)
        val badge = summary.badgeText.ifBlank { WidgetSnapshotStore.formatBadgeCount(count) }
        if (count > 0 && badge.isNotBlank()) {
            views.setViewVisibility(R.id.widget_notif_badge, View.VISIBLE)
            views.setTextViewText(R.id.widget_notif_badge, badge)
        } else {
            views.setViewVisibility(R.id.widget_notif_badge, View.GONE)
        }
        views.setTextViewText(R.id.widget_notif_count_text, WidgetSnapshotStore.formatNotificationHeadline(count))
        val detail = summary.summaryText.ifBlank { "Tap to open notifications" }
        views.setTextViewText(R.id.widget_notif_summary, detail)
    }

    private fun deepLinkIntent(
        context: Context,
        uriString: String,
    ): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = uriString.toUri()
        }
}
