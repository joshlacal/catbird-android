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
 * Material You AppWidget displaying latest cached timeline posts with quick-compose,
 * refresh, and thread deep links.
 */
object FeedGlanceWidget {
    const val ACTION_REFRESH = "blue.catbird.widgets.ACTION_REFRESH_FEED"

    private const val REQUEST_CODE_STRIDE = 10
    private const val REQUEST_OFFSET_HEADER = 0
    private const val REQUEST_OFFSET_COMPOSE = 1
    private const val REQUEST_OFFSET_REFRESH = 2
    private const val REQUEST_OFFSET_ITEM_BASE = 3

    private data class ItemRowIds(
        val containerId: Int,
        val authorId: Int,
        val textId: Int,
    )

    private val itemRows =
        listOf(
            ItemRowIds(R.id.widget_feed_item_1, R.id.widget_feed_item_1_author, R.id.widget_feed_item_1_text),
            ItemRowIds(R.id.widget_feed_item_2, R.id.widget_feed_item_2_author, R.id.widget_feed_item_2_text),
            ItemRowIds(R.id.widget_feed_item_3, R.id.widget_feed_item_3_author, R.id.widget_feed_item_3_text),
        )

    fun buildRemoteViews(
        context: Context,
        feedTitles: List<String> = emptyList(),
        appWidgetId: Int = 0,
    ): RemoteViews {
        val posts =
            feedTitles.filter { it.isNotBlank() }.map { title ->
                FeedWidgetPost(
                    authorLabel = context.getString(R.string.app_name),
                    text = title,
                )
            }
        return buildRemoteViews(
            context = context,
            posts = posts,
            appWidgetId = appWidgetId,
            maxItems = itemRows.size,
            signedOut = false,
        )
    }

    fun buildRemoteViews(
        context: Context,
        posts: List<FeedWidgetPost>,
        appWidgetId: Int = 0,
        maxItems: Int = itemRows.size,
        signedOut: Boolean = false,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_feed)
        val tokens = WidgetThemeTokens.resolve(context)

        applyTheme(views, tokens)
        bindChromeActions(context, views, appWidgetId)
        bindPostRows(context, views, posts, appWidgetId, maxItems.coerceIn(1, itemRows.size), signedOut)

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
        } catch (_: Throwable) {
        }
    }

    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager?,
        appWidgetId: Int,
        posts: List<FeedWidgetPost>,
        maxItems: Int = itemRows.size,
        signedOut: Boolean = false,
    ) {
        val views = buildRemoteViews(context, posts, appWidgetId, maxItems, signedOut)
        try {
            appWidgetManager?.updateAppWidget(appWidgetId, views)
        } catch (_: Throwable) {
        }
    }

    private fun applyTheme(
        views: RemoteViews,
        tokens: WidgetThemeTokens,
    ) {
        views.setTextColor(R.id.widget_feed_title, tokens.textPrimary)
        views.setTextColor(R.id.widget_feed_subtitle, tokens.textSecondary)
        views.setTextColor(R.id.widget_feed_empty, tokens.textSecondary)
        views.setInt(R.id.widget_feed_icon, "setColorFilter", tokens.accent)
        views.setInt(R.id.widget_feed_refresh, "setColorFilter", tokens.tonalContent)
        views.setInt(R.id.widget_feed_compose, "setColorFilter", tokens.onAccent)

        for (row in itemRows) {
            views.setTextColor(row.authorId, tokens.textPrimary)
            views.setTextColor(row.textId, tokens.textSecondary)
        }
    }

    private fun bindChromeActions(
        context: Context,
        views: RemoteViews,
        appWidgetId: Int,
    ) {
        val baseCode = appWidgetId * REQUEST_CODE_STRIDE

        val feedsIntent = deepLinkIntent(context, WidgetSnapshotStore.FEEDS_DEEP_LINK)
        val feedsPi =
            PendingIntent.getActivity(
                context,
                baseCode + REQUEST_OFFSET_HEADER,
                feedsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        views.setOnClickPendingIntent(R.id.widget_feed_header, feedsPi)
        views.setOnClickPendingIntent(R.id.widget_feed_empty, feedsPi)

        val composeIntent = deepLinkIntent(context, WidgetSnapshotStore.COMPOSE_DEEP_LINK)
        val composePi =
            PendingIntent.getActivity(
                context,
                baseCode + REQUEST_OFFSET_COMPOSE,
                composeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        views.setOnClickPendingIntent(R.id.widget_feed_compose, composePi)

        val refreshIntent =
            Intent(context, FeedGlanceWidgetReceiver::class.java).apply {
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
        views.setOnClickPendingIntent(R.id.widget_feed_refresh, refreshPi)
    }

    private fun bindPostRows(
        context: Context,
        views: RemoteViews,
        posts: List<FeedWidgetPost>,
        appWidgetId: Int,
        maxItems: Int,
        signedOut: Boolean,
    ) {
        val visiblePosts = if (signedOut) emptyList() else posts.take(maxItems)
        if (visiblePosts.isEmpty()) {
            views.setViewVisibility(R.id.widget_feed_empty, View.VISIBLE)
            val emptyLabel =
                if (signedOut) {
                    "Sign in to see your timeline"
                } else {
                    "Open Catbird for latest posts"
                }
            views.setTextViewText(R.id.widget_feed_empty, emptyLabel)
            for (row in itemRows) {
                views.setViewVisibility(row.containerId, View.GONE)
            }
            return
        }

        views.setViewVisibility(R.id.widget_feed_empty, View.GONE)
        val baseCode = appWidgetId * REQUEST_CODE_STRIDE
        for ((index, row) in itemRows.withIndex()) {
            val post = visiblePosts.getOrNull(index)
            if (post == null) {
                views.setViewVisibility(row.containerId, View.GONE)
            } else {
                views.setViewVisibility(row.containerId, View.VISIBLE)
                views.setTextViewText(row.authorId, post.authorLabel)
                views.setTextViewText(row.textId, post.text)
                val targetUri = post.postUri ?: WidgetSnapshotStore.FEEDS_DEEP_LINK
                val rowIntent = deepLinkIntent(context, targetUri)
                val rowPi =
                    PendingIntent.getActivity(
                        context,
                        baseCode + REQUEST_OFFSET_ITEM_BASE + index,
                        rowIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                views.setOnClickPendingIntent(row.containerId, rowPi)
            }
        }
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
