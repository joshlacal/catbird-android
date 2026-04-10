package blue.catbird.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.theme.CatbirdTextStyles
import blue.catbird.ui.theme.CatbirdTheme
import blue.catbird.ui.theme.CatbirdThemePreview

/**
 * Row of post interaction buttons: reply, repost, like, and share.
 *
 * @param replyCount Number of replies.
 * @param repostCount Number of reposts.
 * @param likeCount Number of likes.
 * @param isLiked Whether the current user has liked this post.
 * @param isReposted Whether the current user has reposted this post.
 * @param onReply Callback when reply is tapped.
 * @param onRepost Callback when repost is tapped.
 * @param onLike Callback when like is tapped.
 * @param onShare Callback when share is tapped.
 * @param modifier Modifier applied to the row.
 */
@Composable
fun PostActionBar(
    replyCount: Int,
    repostCount: Int,
    likeCount: Int,
    isLiked: Boolean,
    isReposted: Boolean,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Reply
        ActionButton(
            icon = CatbirdIcons.messageSquare,
            contentDescription = "Reply",
            count = replyCount,
            isActive = false,
            activeColor = MaterialTheme.colorScheme.primary,
            onClick = onReply,
        )

        // Repost
        ActionButton(
            icon = CatbirdIcons.repeat2,
            contentDescription = "Repost",
            count = repostCount,
            isActive = isReposted,
            activeColor = CatbirdTheme.extendedColors.success,
            onClick = onRepost,
        )

        // Like
        ActionButton(
            icon = CatbirdIcons.heart,
            contentDescription = "Like",
            count = likeCount,
            isActive = isLiked,
            activeColor = MaterialTheme.colorScheme.error,
            onClick = onLike,
        )

        // Share
        IconButton(onClick = onShare) {
            Icon(
                imageVector = Icons.Outlined.Share,
                contentDescription = "Share",
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActionButton(
    icon: ImageVector,
    contentDescription: String,
    count: Int,
    isActive: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
) {
    val tint = if (isActive) activeColor else MaterialTheme.colorScheme.onSurfaceVariant

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(20.dp),
                tint = tint,
            )
        }
        if (count > 0) {
            Spacer(modifier = Modifier.width(2.dp))
            Text(
                text = formatCount(count),
                style = CatbirdTextStyles.ActionCount,
                color = tint,
            )
        }
    }
}

/** Compact count formatter (e.g. 1200 → "1.2K"). */
private fun formatCount(count: Int): String = when {
    count < 1_000 -> count.toString()
    count < 10_000 -> {
        val k = count / 100
        "${k / 10}.${k % 10}K"
    }
    count < 1_000_000 -> "${count / 1_000}K"
    else -> {
        val m = count / 100_000
        "${m / 10}.${m % 10}M"
    }
}

// ---------------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------------

@Preview(showBackground = true)
@Composable
private fun PostActionBarPreview() {
    CatbirdThemePreview {
        PostActionBar(
            replyCount = 12,
            repostCount = 45,
            likeCount = 1_200,
            isLiked = false,
            isReposted = false,
            onReply = {},
            onRepost = {},
            onLike = {},
            onShare = {},
        )
    }
}

@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PostActionBarActiveDarkPreview() {
    CatbirdThemePreview(darkTheme = true) {
        PostActionBar(
            replyCount = 3,
            repostCount = 1,
            likeCount = 89,
            isLiked = true,
            isReposted = true,
            onReply = {},
            onRepost = {},
            onLike = {},
            onShare = {},
        )
    }
}
