package blue.catbird.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Full post card suitable for feeds and timelines.
 *
 * Renders an author row (avatar + name + handle), text body, an optional
 * embed slot, a timestamp, and an action bar (reply / repost / like / share).
 *
 * @param displayName Author display name.
 * @param handle Author handle (e.g. "@alice.bsky.social").
 * @param avatarUrl Author avatar URL (nullable).
 * @param text Post text content.
 * @param timestamp Human-readable relative timestamp.
 * @param replyCount Number of replies.
 * @param repostCount Number of reposts.
 * @param likeCount Number of likes.
 * @param isLiked Whether the current user has liked this post.
 * @param isReposted Whether the current user has reposted this post.
 * @param onReply Callback when reply is tapped.
 * @param onRepost Callback when repost is tapped.
 * @param onLike Callback when like is tapped.
 * @param onShare Callback when share is tapped.
 * @param onPostClick Callback when the post body is tapped.
 * @param onAuthorClick Callback when the author row is tapped.
 * @param modifier Modifier applied to the card surface.
 * @param embed Optional composable for media embeds, link cards, or quoted posts.
 * @param showDivider Whether to show a bottom divider.
 */
@Composable
fun PostCard(
    displayName: String,
    handle: String,
    avatarUrl: String?,
    text: String,
    timestamp: String,
    replyCount: Int,
    repostCount: Int,
    likeCount: Int,
    isLiked: Boolean,
    isReposted: Boolean,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onShare: () -> Unit,
    onPostClick: () -> Unit,
    onAuthorClick: () -> Unit,
    modifier: Modifier = Modifier,
    embed: @Composable (() -> Unit)? = null,
    showDivider: Boolean = true,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            Column(
                modifier = Modifier
                    .clickable(onClick = onPostClick)
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp),
            ) {
                // Author row
                UserRow(
                    displayName = displayName,
                    handle = handle,
                    avatarUrl = avatarUrl,
                    onClick = onAuthorClick,
                    modifier = Modifier.padding(0.dp), // override internal padding
                    trailing = {
                        Text(
                            text = timestamp,
                            style = CatbirdTextStyles.Timestamp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Post body
                Text(
                    text = text,
                    style = CatbirdTextStyles.PostBody,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 12,
                    overflow = TextOverflow.Ellipsis,
                )

                // Optional embed
                if (embed != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        embed()
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Action bar
                PostActionBar(
                    replyCount = replyCount,
                    repostCount = repostCount,
                    likeCount = likeCount,
                    isLiked = isLiked,
                    isReposted = isReposted,
                    onReply = onReply,
                    onRepost = onRepost,
                    onLike = onLike,
                    onShare = onShare,
                )
            }

            if (showDivider) {
                HorizontalDivider(
                    color = CatbirdTheme.extendedColors.divider,
                    thickness = 0.5.dp,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun PostCardPreview() {
    CatbirdThemePreview {
        PostCard(
            displayName = "Alice Johnson",
            handle = "@alice.bsky.social",
            avatarUrl = null,
            text = "Just shipped a new feature in our Catbird app! " +
                "The new group chat experience is looking fantastic. 🐦",
            timestamp = "2h",
            replyCount = 5,
            repostCount = 12,
            likeCount = 87,
            isLiked = false,
            isReposted = false,
            onReply = {},
            onRepost = {},
            onLike = {},
            onShare = {},
            onPostClick = {},
            onAuthorClick = {},
        )
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PostCardDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        PostCard(
            displayName = "Bob Smith",
            handle = "@bob.bsky.social",
            avatarUrl = null,
            text = "Really enjoying the decentralized future of social media. " +
                "AT Protocol is the way forward!",
            timestamp = "15m",
            replyCount = 2,
            repostCount = 0,
            likeCount = 23,
            isLiked = true,
            isReposted = false,
            onReply = {},
            onRepost = {},
            onLike = {},
            onShare = {},
            onPostClick = {},
            onAuthorClick = {},
        )
    }
}
