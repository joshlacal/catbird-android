package blue.catbird.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FeedGlanceWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshWorker.schedulePeriodic(context)
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        super.onReceive(context, intent)
        if (intent.action == FeedGlanceWidget.ACTION_REFRESH) {
            WidgetRefreshWorker.enqueueImmediate(context)
            refreshFromLocalCache(context)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (appWidgetId in appWidgetIds) {
            val minHeight =
                appWidgetManager
                    .getAppWidgetOptions(appWidgetId)
                    .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140)
            FeedGlanceWidget.updateWidget(
                context = context,
                appWidgetManager = appWidgetManager,
                appWidgetId = appWidgetId,
                posts = emptyList(),
                maxItems = WidgetSnapshotStore.maxFeedItemsForMinHeightDp(minHeight),
            )
        }
        WidgetRefreshWorker.schedulePeriodic(context)
        refreshFromLocalCache(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        refreshFromLocalCache(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val manager = AppWidgetManager.getInstance(context)
        val notifIds =
            manager.getAppWidgetIds(
                android.content.ComponentName(context, NotificationGlanceWidgetReceiver::class.java),
            )
        if (notifIds.isEmpty()) {
            WidgetRefreshWorker.cancelPeriodic(context)
        }
    }

    private fun refreshFromLocalCache(context: Context) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                WidgetRefreshWorker.refreshAllWidgets(appContext, fetchRemoteNotifications = false)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
