package blue.catbird.ui.previews

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData

private val samplePost =
    PostCardData(
        authorName = "Catbird",
        authorHandle = "catbird.blue",
        authorAvatarUrl = null,
        authorDid = "did:plc:catbirdpreview00000000",
        text = "Material You home screen widgets, predictive back lightbox dismiss, and a fresh preview gallery on Android.",
        likeCount = 128,
        repostCount = 24,
        replyCount = 9,
        timeAgo = "2h",
        formattedTimeAgo = "2h",
        postUri = "at://did:plc:catbirdpreview00000000/app.bsky.feed.post/preview1",
    )

@Composable
internal fun CatbirdPreviewHost(
    darkTheme: Boolean,
    darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
    content: @Composable () -> Unit,
) {
    CatbirdTheme(
        darkTheme = darkTheme,
        darkThemeMode = darkThemeMode,
    ) {
        Surface(color = MaterialTheme.colorScheme.background) {
            content()
        }
    }
}

@Composable
private fun PostCardPreviewContent() {
    PostCard(
        post = samplePost,
        onPostClick = {},
        onAuthorClick = {},
        onReplyClick = {},
        onRepostClick = {},
        onQuoteClick = {},
        onLikeClick = {},
        onBookmarkClick = {},
    )
}

@Preview(name = "PostCard - Light", showBackground = true, widthDp = 412)
@Preview(name = "PostCard - 320dp", showBackground = true, widthDp = 320)
@Preview(name = "PostCard - Font 2.0x", showBackground = true, widthDp = 412, fontScale = 2.0f)
@Composable
private fun PostCardLightPreview() {
    CatbirdPreviewHost(darkTheme = false) { PostCardPreviewContent() }
}

@Preview(name = "PostCard - Dim", showBackground = true, widthDp = 412)
@Preview(name = "PostCard - Dim 320dp Font 2.0x", showBackground = true, widthDp = 320, fontScale = 2.0f)
@Composable
private fun PostCardDimPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) { PostCardPreviewContent() }
}

@Preview(name = "PostCard - TrueBlack", showBackground = true, widthDp = 412)
@Composable
private fun PostCardTrueBlackPreview() {
    CatbirdPreviewHost(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) { PostCardPreviewContent() }
}
