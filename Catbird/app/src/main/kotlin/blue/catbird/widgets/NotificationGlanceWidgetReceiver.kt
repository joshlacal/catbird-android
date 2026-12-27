package blue.catbird.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NotificationGlanceWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshWorker.schedulePeriodic(context)
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        super.onReceive(context, intent)
        if (intent.action == NotificationGlanceWidget.ACTION_REFRESH) {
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
            NotificationGlanceWidget.updateWidget(context, appWidgetManager, appWidgetId, 0)
        }
        WidgetRefreshWorker.schedulePeriodic(context)
        refreshFromLocalCache(context)
        WidgetRefreshWorker.enqueueImmediate(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val manager = AppWidgetManager.getInstance(context)
        val feedIds = manager.getAppWidgetIds(ComponentName(context, FeedGlanceWidgetReceiver::class.java))
        if (feedIds.isEmpty()) {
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
