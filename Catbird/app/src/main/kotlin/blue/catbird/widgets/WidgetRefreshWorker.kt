package blue.catbird.widgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.domain.model.NotificationFilter
import blue.catbird.widgets.WidgetSnapshotStore.toFeedWidgetPost
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Lightweight background updater for Catbird home screen widgets.
 * Reads cached timeline posts from Room and refreshes unread notification summary.
 */
class WidgetRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val outcome = runCatching { refreshAllWidgets(applicationContext, fetchRemoteNotifications = true) }
        val error = outcome.exceptionOrNull()
        return when {
            error is CancellationException -> throw error
            error != null -> {
                Timber.w(error, "WidgetRefreshWorker failed")
                Result.retry()
            }
            else -> Result.success()
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "catbird_widget_periodic_refresh"
        private const val IMMEDIATE_WORK_NAME = "catbird_widget_immediate_refresh"

        fun schedulePeriodic(context: Context) {
            runCatching {
                val request =
                    PeriodicWorkRequestBuilder<WidgetRefreshWorker>(30, TimeUnit.MINUTES)
                        .build()
                WorkManager
                    .getInstance(context.applicationContext)
                    .enqueueUniquePeriodicWork(
                        PERIODIC_WORK_NAME,
                        ExistingPeriodicWorkPolicy.KEEP,
                        request,
                    )
            }.onFailure {
                Timber.w(it, "Unable to schedule periodic widget refresh")
            }
        }

        fun enqueueImmediate(context: Context) {
            runCatching {
                val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
                WorkManager
                    .getInstance(context.applicationContext)
                    .enqueueUniqueWork(
                        IMMEDIATE_WORK_NAME,
                        ExistingWorkPolicy.REPLACE,
                        request,
                    )
            }.onFailure {
                Timber.w(it, "Unable to enqueue immediate widget refresh")
            }
        }

        fun cancelPeriodic(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }

        suspend fun refreshAllWidgets(
            context: Context,
            fetchRemoteNotifications: Boolean,
        ) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val feedIds = manager.getAppWidgetIds(ComponentName(appContext, FeedGlanceWidgetReceiver::class.java))
            val notifIds = manager.getAppWidgetIds(ComponentName(appContext, NotificationGlanceWidgetReceiver::class.java))
            if (feedIds.isEmpty() && notifIds.isEmpty()) return

            val entryPoint =
                runCatching {
                    EntryPointAccessors.fromApplication(appContext, CatbirdWidgetEntryPoint::class.java)
                }.getOrNull() ?: return

            val accountManager = entryPoint.accountManager()
            val ownerDid =
                accountManager.currentDid.value ?: run {
                    accountManager.refresh()
                    accountManager.currentDid.value
                }

            if (feedIds.isNotEmpty()) {
                refreshFeedWidgets(appContext, manager, feedIds, entryPoint, ownerDid)
            }
            if (notifIds.isNotEmpty()) {
                refreshNotificationWidgets(appContext, manager, notifIds, entryPoint, ownerDid, fetchRemoteNotifications)
            }
        }

        private suspend fun refreshFeedWidgets(
            appContext: Context,
            manager: AppWidgetManager,
            feedIds: IntArray,
            entryPoint: CatbirdWidgetEntryPoint,
            ownerDid: String?,
        ) {
            val posts =
                if (ownerDid != null) {
                    runCatching {
                        entryPoint
                            .appDatabase()
                            .cachedPostDao()
                            .getFeedPosts(FeedDescriptor.Following.key, ownerDid, limit = 3)
                            .map { it.toFeedWidgetPost() }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            for (widgetId in feedIds) {
                val minHeight =
                    manager
                        .getAppWidgetOptions(widgetId)
                        .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140)
                FeedGlanceWidget.updateWidget(
                    context = appContext,
                    appWidgetManager = manager,
                    appWidgetId = widgetId,
                    posts = posts,
                    maxItems = WidgetSnapshotStore.maxFeedItemsForMinHeightDp(minHeight),
                    signedOut = ownerDid == null,
                )
            }
        }

        private suspend fun refreshNotificationWidgets(
            appContext: Context,
            manager: AppWidgetManager,
            notifIds: IntArray,
            entryPoint: CatbirdWidgetEntryPoint,
            ownerDid: String?,
            fetchRemoteNotifications: Boolean,
        ) {
            val summary =
                if (ownerDid == null) {
                    WidgetSnapshotStore.clearNotifications(appContext)
                    NotificationWidgetSummary(
                        unreadCount = 0,
                        summaryText = "Sign in to view notifications",
                    )
                } else {
                    resolveNotificationSummary(appContext, entryPoint, ownerDid, fetchRemoteNotifications)
                }
            for (widgetId in notifIds) {
                NotificationGlanceWidget.updateWidget(
                    context = appContext,
                    appWidgetManager = manager,
                    appWidgetId = widgetId,
                    summary = summary,
                )
            }
        }

        private suspend fun resolveNotificationSummary(
            context: Context,
            entryPoint: CatbirdWidgetEntryPoint,
            ownerDid: String,
            fetchRemote: Boolean,
        ): NotificationWidgetSummary {
            val remote =
                if (fetchRemote) {
                    entryPoint
                        .notificationRepository()
                        .getFeedPage(
                            filter = NotificationFilter.ALL,
                            cursor = null,
                            limit = 30,
                            hydrateSubjects = false,
                        ).getOrNull()
                        ?.let { page ->
                            NotificationWidgetSummary(
                                unreadCount = page.unreadCountOnPage,
                                summaryText = WidgetSnapshotStore.formatNotificationSummary(page.items),
                                badgeText = WidgetSnapshotStore.formatBadgeCount(page.unreadCountOnPage),
                                updatedAtMs = System.currentTimeMillis(),
                            ).also { WidgetSnapshotStore.writeNotifications(context, ownerDid, it) }
                        }
                } else {
                    null
                }
            return remote
                ?: WidgetSnapshotStore.readNotifications(context, ownerDid)
                ?: badgeFallbackSummary(entryPoint.unreadNotificationsManager().badgeLabel.value)
        }

        private fun badgeFallbackSummary(badge: String): NotificationWidgetSummary {
            val parsedCount =
                when {
                    badge == "30+" -> 30
                    badge.isBlank() -> 0
                    else -> badge.toIntOrNull() ?: 0
                }
            return NotificationWidgetSummary(
                unreadCount = parsedCount,
                summaryText = if (parsedCount > 0) "Tap to open notifications" else "No new notifications",
                badgeText = WidgetSnapshotStore.formatBadgeCount(parsedCount),
            )
        }
    }
}
