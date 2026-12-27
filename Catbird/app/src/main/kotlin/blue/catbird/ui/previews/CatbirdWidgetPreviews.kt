package blue.catbird.ui.previews

import android.content.res.Configuration
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import blue.catbird.theme.DarkThemeMode
import blue.catbird.widgets.FeedGlanceWidget
import blue.catbird.widgets.FeedWidgetPost
import blue.catbird.widgets.NotificationGlanceWidget
import blue.catbird.widgets.NotificationWidgetSummary

private val sampleWidgetPosts =
    listOf(
        FeedWidgetPost(
            authorLabel = "Catbird · 4m",
            text = "Fresh Material You widgets now read directly from your cached Room timeline.",
            postUri = "at://did:plc:catbirdpreview00000000/app.bsky.feed.post/1",
            timestampLabel = "4m",
        ),
        FeedWidgetPost(
            authorLabel = "AT Protocol · 18m",
            text = "Tap any row on the home screen widget to jump straight into the thread.",
            postUri = "at://did:plc:catbirdpreview00000000/app.bsky.feed.post/2",
            timestampLabel = "18m",
        ),
        FeedWidgetPost(
            authorLabel = "Android Team · 1h",
            text = "Predictive Back now smoothly scales and fades the media lightbox.",
            postUri = "at://did:plc:catbirdpreview00000000/app.bsky.feed.post/3",
            timestampLabel = "1h",
        ),
    )

@Composable
private fun WidgetsPreviewContent() {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AndroidView(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(250.dp),
            factory = { context ->
                val container = FrameLayout(context)
                val views =
                    FeedGlanceWidget.buildRemoteViews(
                        context = context,
                        posts = sampleWidgetPosts,
                        appWidgetId = 1,
                        maxItems = 3,
                    )
                container.addView(views.apply(context, container))
                container
            },
        )
        AndroidView(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(190.dp),
            factory = { context ->
                val container = FrameLayout(context)
                val views =
                    NotificationGlanceWidget.buildRemoteViews(
                        context = context,
                        summary =
                            NotificationWidgetSummary(
                                unreadCount = 7,
                                summaryText = "Alice +2 liked your post",
                                badgeText = "7",
                            ),
                        appWidgetId = 2,
                    )
                container.addView(views.apply(context, container))
                container
            },
        )
    }
}

@Preview(name = "Widgets - Light", showBackground = true, widthDp = 360)
@Preview(name = "Widgets - 320dp", showBackground = true, widthDp = 320)
@Preview(name = "Widgets - Font 2.0x", showBackground = true, widthDp = 360, fontScale = 2.0f)
@Composable
private fun WidgetsLightPreview() {
    CatbirdPreviewHost(darkTheme = false) { WidgetsPreviewContent() }
}

@Preview(name = "Widgets - Dim", showBackground = true, widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WidgetsDimPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) { WidgetsPreviewContent() }
}

@Preview(name = "Widgets - TrueBlack", showBackground = true, widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WidgetsTrueBlackPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) { WidgetsPreviewContent() }
}
