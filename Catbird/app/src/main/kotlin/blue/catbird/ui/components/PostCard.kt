package blue.catbird.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.Color
import blue.catbird.ui.icons.CatbirdIcons
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import blue.catbird.domain.model.ExternalLink
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.time.Duration
import java.time.Instant

data class PostCardData(
    val authorName: String,
    val authorHandle: String,
    val authorAvatarUrl: String?,
    val authorDid: String,
    val text: String,
    val likeCount: Int = 0,
    val repostCount: Int = 0,
    val replyCount: Int = 0,
    val timeAgo: String = "",
    val postUri: String = "",
    val embed: FeedEmbed? = null,
    val cid: String = "",
    val likeUri: String? = null,
    val repostUri: String? = null,
)

@Composable
fun PostCard(
    post: PostCardData,
    onPostClick: () -> Unit = {},
    onAuthorClick: () -> Unit = {},
    onReplyClick: () -> Unit = {},
    onRepostClick: () -> Unit = {},
    onQuoteClick: () -> Unit = {},
    onLikeClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Memoize the relative-time string so Instant.parse + Duration.between only
    // runs when the source timestamp changes (not on every recomposition).
    val timeAgo = remember(post.timeAgo) { formatRelativeTime(post.timeAgo) }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPostClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvatarImage(
                avatarUrl = post.authorAvatarUrl,
                displayName = post.authorName,
                size = 40.dp,
                onClick = onAuthorClick,
            )

            Column(modifier = Modifier.weight(1f)) {
                // Author line: name · handle · time
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = post.authorName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = " @${post.authorHandle}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = " · $timeAgo",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }

                // Post body
                if (post.text.isNotBlank()) {
                    Text(
                        text = post.text,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                // Image embeds
                PostEmbed(
                    embed = post.embed,
                    modifier = Modifier.padding(top = 8.dp),
                )

                // Action row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ActionButton(
                        icon = CatbirdIcons.messageSquare,
                        count = post.replyCount,
                        contentDescription = "Reply",
                        onClick = onReplyClick,
                    )
                    val repostColor = if (post.repostUri != null) Color(0xFF30A46C) else MaterialTheme.colorScheme.onSurfaceVariant
                    var showRepostMenu by remember { mutableStateOf(false) }
                    Box {
                        ActionButton(
                            icon = CatbirdIcons.repeat2,
                            count = post.repostCount,
                            contentDescription = "Repost",
                            tint = repostColor,
                            onClick = { showRepostMenu = true },
                        )
                        DropdownMenu(
                            expanded = showRepostMenu,
                            onDismissRequest = { showRepostMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Repost") },
                                onClick = {
                                    showRepostMenu = false
                                    onRepostClick()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Quote") },
                                onClick = {
                                    showRepostMenu = false
                                    onQuoteClick()
                                }
                            )
                        }
                    }
                    val (likeIcon, likeColor) = if (post.likeUri != null) {
                        Icons.Filled.Favorite to Color(0xFFE5484D)
                    } else {
                        CatbirdIcons.heart to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    ActionButton(
                        icon = likeIcon,
                        count = post.likeCount,
                        contentDescription = "Like",
                        tint = likeColor,
                        onClick = onLikeClick,
                    )
                    ActionButton(
                        icon = Icons.Outlined.BookmarkBorder,
                        count = 0,
                        contentDescription = "Bookmark",
                    )
                }
            }
        }

        HorizontalDivider(
            color = MaterialTheme.colorScheme.surfaceVariant,
            thickness = 0.5.dp,
        )
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    count: Int,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(18.dp),
            tint = tint,
        )
        if (count > 0) {
            Text(
                text = formatCount(count),
                style = MaterialTheme.typography.labelMedium,
                color = tint,
            )
        }
    }
}

@Composable
fun PostEmbed(
    embed: FeedEmbed?,
    modifier: Modifier = Modifier,
) {
    when (embed) {
        is FeedEmbed.Images -> {
            if (embed.images.isNotEmpty()) {
                ImageEmbed(images = embed.images, modifier = modifier)
            }
        }
        is FeedEmbed.External -> ExternalEmbed(link = embed.link, modifier = modifier)
        is FeedEmbed.Video -> VideoEmbed(video = embed, modifier = modifier)
        // Quote-post record cards are handled separately (QA-4); render only the
        // media half of a record-with-media embed here.
        is FeedEmbed.RecordWithMedia -> PostEmbed(embed = embed.media, modifier = modifier)
        else -> Unit
    }
}

@Composable
private fun ImageEmbed(
    images: List<FeedImage>,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val ctx = LocalContext.current
    var fullscreenImage by remember { mutableStateOf<FeedImage?>(null) }
    // Per-request RGB_565: image embeds are crop-clipped thumbnails — alpha not needed.
    // Halves the bitmap heap footprint vs ARGB_8888 (default). Do NOT apply this loader-wide
    // — avatars and stickers may carry alpha.
    when (images.size) {
        1 -> {
            val img = images[0]
            val ratio = img.aspectRatio?.let { (w, h) -> w.toFloat() / h.toFloat() } ?: (16f / 9f)
            val request = remember(img.thumb) {
                ImageRequest.Builder(ctx)
                    .data(img.thumb)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = img.alt.ifBlank { null },
                contentScale = ContentScale.Crop,
                modifier = modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio.coerceIn(0.5f, 3f))
                    .clip(shape)
                    .clickable { fullscreenImage = img },
            )
        }
        else -> {
            // 2-4 images in a 2-column grid
            val rows = images.chunked(2)
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (row in rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (img in row) {
                            val request = remember(img.thumb) {
                                ImageRequest.Builder(ctx)
                                    .data(img.thumb)
                                    .bitmapConfig(Bitmap.Config.RGB_565)
                                    .build()
                            }
                            AsyncImage(
                                model = request,
                                contentDescription = img.alt.ifBlank { null },
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(shape)
                                    .clickable { fullscreenImage = img },
                            )
                        }
                        // Fill remaining space if odd count
                        if (row.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    fullscreenImage?.let { img ->
        FullscreenImageDialog(image = img, onDismiss = { fullscreenImage = null })
    }
}

/**
 * Placeholder fullscreen image viewer: dims the screen and shows the fullsize
 * image, tap-to-dismiss. A richer viewer (pinch-zoom, pager across the grid) is
 * a follow-up; this unblocks tapping a feed image to see it full-bleed.
 */
@Composable
private fun FullscreenImageDialog(
    image: FeedImage,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = image.fullsize,
                contentDescription = image.alt.ifBlank { null },
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * External link card: optional thumbnail, title, and source domain in an
 * outlined card. Tapping opens the link in the system browser.
 */
@Composable
private fun ExternalEmbed(
    link: ExternalLink,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val domain = remember(link.uri) { extractDomain(link.uri) }
    OutlinedCard(
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable { runCatching { uriHandler.openUri(link.uri) } },
    ) {
        Column {
            if (!link.thumb.isNullOrBlank()) {
                AsyncImage(
                    model = link.thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.91f),
                )
            }
            Column(modifier = Modifier.padding(12.dp)) {
                if (domain.isNotBlank()) {
                    Text(
                        text = domain,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (link.title.isNotBlank()) {
                    Text(
                        text = link.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (link.description.isNotBlank()) {
                    Text(
                        text = link.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/**
 * Video embed: thumbnail with a centered play badge. Playback is not wired yet
 * (Media3 integration is a follow-up — QA-2 note); the badge is presentational
 * and navigates nowhere.
 */
@Composable
private fun VideoEmbed(
    video: FeedEmbed.Video,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        if (!video.thumbnail.isNullOrBlank()) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = video.alt?.ifBlank { null },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = "Play video",
                tint = Color.White,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

/** Extracts a display domain (host without leading www.) from a URL. */
private fun extractDomain(uri: String): String = try {
    java.net.URI(uri).host?.removePrefix("www.") ?: ""
} catch (_: Exception) {
    ""
}

private fun formatRelativeTime(isoTimestamp: String): String {
    if (isoTimestamp.isBlank()) return ""
    return try {
        val instant = Instant.parse(isoTimestamp)
        val duration = Duration.between(instant, Instant.now())
        val seconds = duration.seconds
        when {
            seconds < 60 -> "${seconds}s"
            seconds < 3600 -> "${seconds / 60}m"
            seconds < 86400 -> "${seconds / 3600}h"
            seconds < 604800 -> "${seconds / 86400}d"
            else -> "${seconds / 604800}w"
        }
    } catch (_: Exception) {
        isoTimestamp
    }
}

private fun formatCount(count: Int): String = when {
    count < 1000 -> count.toString()
    count < 10_000 -> String.format("%.1fK", count / 1000.0).replace(".0K", "K")
    count < 1_000_000 -> "${count / 1000}K"
    else -> String.format("%.1fM", count / 1_000_000.0).replace(".0M", "M")
}
