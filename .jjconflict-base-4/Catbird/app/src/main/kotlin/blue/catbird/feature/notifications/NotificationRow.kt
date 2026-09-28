package blue.catbird.feature.notifications

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.NotificationAuthor
import blue.catbird.domain.model.NotificationItem
import blue.catbird.domain.model.NotificationType
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import java.time.Duration
import java.time.Instant

@Composable
fun NotificationFeedRow(
    item: NotificationItem,
    onPostClick: (String) -> Unit,
    onAuthorClick: (String) -> Unit,
    onFeedClick: (String) -> Unit,
    onActivityClick: (List<String>) -> Unit,
    onRepostToggle: (FeedPost) -> Unit = {},
    onLikeToggle: (FeedPost) -> Unit = {},
    onBookmarkToggle: (FeedPost) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    when (item.type) {
        NotificationType.REPLY,
        NotificationType.MENTION,
        NotificationType.QUOTE -> {
            val post = item.subjectPost
            if (post != null) {
                val cardData = PostCardData(
                    authorName = post.author.displayName ?: post.author.handle,
                    authorHandle = post.author.handle,
                    authorAvatarUrl = post.author.avatarUrl,
                    authorDid = post.author.did,
                    text = post.text,
                    likeCount = post.likeCount,
                    repostCount = post.repostCount,
                    replyCount = post.replyCount,
                    timeAgo = post.indexedAt,
                    postUri = post.uri,
                    embed = post.embed,
                    cid = post.cid,
                    likeUri = post.likeUri,
                    repostUri = post.repostUri,
                    isBookmarked = post.isBookmarked,
                )
                val unreadBackground = if (!item.primary.isRead) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                } else {
                    Color.Transparent
                }

                Box(modifier = modifier.background(unreadBackground)) {
                    PostCard(
                        post = cardData,
                        onPostClick = { onPostClick(post.uri) },
                        onAuthorClick = { onAuthorClick(post.author.did) },
                        onReplyClick = { onPostClick(post.uri) },
                        onRepostClick = { onRepostToggle(post) },
                        onQuoteClick = { onPostClick(post.uri) },
                        onLikeClick = { onLikeToggle(post) },
                        onBookmarkClick = { onBookmarkToggle(post) },
                    )
                }
            }
        }

        NotificationType.POST_LIKE,
        NotificationType.FEEDGEN_LIKE,
        NotificationType.REPOST,
        NotificationType.FOLLOW,
        NotificationType.STARTERPACK_JOINED,
        NotificationType.VERIFIED,
        NotificationType.UNVERIFIED,
        NotificationType.LIKE_VIA_REPOST,
        NotificationType.REPOST_VIA_REPOST,
        NotificationType.SUBSCRIBED_POST -> {
            AggregatedNotificationRow(
                item = item,
                onClick = {
                    when (item.type) {
                        NotificationType.POST_LIKE,
                        NotificationType.REPOST,
                        NotificationType.LIKE_VIA_REPOST,
                        NotificationType.REPOST_VIA_REPOST -> {
                            item.subjectUri?.let { onPostClick(it) }
                        }
                        NotificationType.FEEDGEN_LIKE -> {
                            item.subjectUri?.let { onFeedClick(it) }
                        }
                        NotificationType.FOLLOW,
                        NotificationType.STARTERPACK_JOINED,
                        NotificationType.VERIFIED,
                        NotificationType.UNVERIFIED -> {
                            onAuthorClick(item.primary.author.did)
                        }
                        NotificationType.SUBSCRIBED_POST -> {
                            val uris = (listOf(item.primary.uri) + item.additional.map { it.uri }).take(25)
                            onActivityClick(uris)
                        }
                        else -> {}
                    }
                },
                onAuthorClick = onAuthorClick,
                modifier = modifier,
            )
        }

        NotificationType.UNKNOWN -> {}
    }
}

@Composable
private fun AggregatedNotificationRow(
    item: NotificationItem,
    onClick: () -> Unit,
    onAuthorClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isExpanded by rememberSaveable(item.key) { mutableStateOf(false) }

    val unreadBackground = if (!item.primary.isRead) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        Color.Transparent
    }

    val (icon, iconTint) = getNotificationIconAndColor(item.type)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(unreadBackground)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            // Icon column
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .padding(top = 2.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp),
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Body column
            Column(modifier = Modifier.weight(1f)) {
                // Avatar strip (tappable to expand)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isExpanded = !isExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val displayAuthors = item.authors.take(5)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy((-6).dp),
                    ) {
                        displayAuthors.forEach { author ->
                            AvatarImage(
                                avatarUrl = author.avatarUrl,
                                contentDescription = author.displayName ?: author.handle,
                                size = 32.dp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onAuthorClick(author.did) },
                            )
                        }
                    }

                    if (item.authors.size > 5) {
                        val extra = item.authors.size - 5
                        Box(
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant,
                                    CircleShape,
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "+$extra",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Text(
                        text = formatRelativeTime(item.primary.indexedAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Expanded author list
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically(),
                    exit = shrinkVertically(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 4.dp),
                    ) {
                        item.authors.forEach { author ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAuthorClick(author.did) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AvatarImage(
                                    avatarUrl = author.avatarUrl,
                                    contentDescription = null,
                                    size = 24.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = author.displayName ?: author.handle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "@${author.handle}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Headline text
                val headline = buildHeadlineText(item)
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium,
                )

                // Subject post preview if present
                item.subjectPost?.let { post ->
                    if (post.text.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = post.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

private fun getNotificationIconAndColor(type: NotificationType): Pair<ImageVector, Color> = when (type) {
    NotificationType.POST_LIKE,
    NotificationType.LIKE_VIA_REPOST -> Icons.Filled.Favorite to Color(0xFFE91E63)
    NotificationType.FEEDGEN_LIKE -> Icons.Filled.AutoAwesome to Color(0xFF9C27B0)
    NotificationType.REPOST,
    NotificationType.REPOST_VIA_REPOST -> Icons.Filled.Repeat to Color(0xFF4CAF50)
    NotificationType.FOLLOW -> Icons.Filled.PersonAdd to Color(0xFF2196F3)
    NotificationType.MENTION -> Icons.Filled.AlternateEmail to Color(0xFF2196F3)
    NotificationType.REPLY -> Icons.Filled.ChatBubbleOutline to Color(0xFF2196F3)
    NotificationType.QUOTE -> Icons.Filled.FormatQuote to Color(0xFF2196F3)
    NotificationType.STARTERPACK_JOINED -> Icons.Filled.Category to Color(0xFF9C27B0)
    NotificationType.VERIFIED -> Icons.Filled.CheckCircle to Color(0xFF2196F3)
    NotificationType.UNVERIFIED -> Icons.Filled.RemoveCircleOutline to Color(0xFF757575)
    NotificationType.SUBSCRIBED_POST -> Icons.Filled.NotificationsActive to Color(0xFF2196F3)
    NotificationType.UNKNOWN -> Icons.Filled.ChatBubbleOutline to Color(0xFF757575)
}

private fun buildHeadlineText(item: NotificationItem) = buildAnnotatedString {
    val authors = item.authors
    val firstAuthor = authors.firstOrNull()
    val firstName = firstAuthor?.displayName ?: firstAuthor?.handle ?: "Someone"

    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
        append(firstName)
    }

    if (authors.size > 1) {
        val extra = authors.size - 1
        append(" and $extra other${if (extra > 1) "s" else ""}")
    }

    when (item.type) {
        NotificationType.POST_LIKE -> append(" liked your post")
        NotificationType.FEEDGEN_LIKE -> append(" liked your custom feed")
        NotificationType.REPOST -> append(" reposted your post")
        NotificationType.LIKE_VIA_REPOST -> append(" liked your repost")
        NotificationType.REPOST_VIA_REPOST -> append(" reposted your repost")
        NotificationType.FOLLOW -> {
            if (item.isFollowBack) {
                append(" followed you back")
            } else if (item.subjectStarterPackName != null) {
                append(" followed you via starter pack ${item.subjectStarterPackName}")
            } else {
                append(" followed you")
            }
        }
        NotificationType.STARTERPACK_JOINED -> {
            val packName = item.subjectStarterPackName
            if (packName != null) {
                append(" signed up with your starter pack $packName")
            } else {
                append(" signed up with your starter pack")
            }
        }
        NotificationType.VERIFIED -> append(" verified you")
        NotificationType.UNVERIFIED -> append(" removed verification")
        NotificationType.SUBSCRIBED_POST -> append(" posted new updates")
        NotificationType.REPLY -> append(" replied to your post")
        NotificationType.MENTION -> append(" mentioned you")
        NotificationType.QUOTE -> append(" quoted your post")
        NotificationType.UNKNOWN -> append(" interacted with you")
    }
}

private fun formatRelativeTime(dateStr: String): String {
    return try {
        val instant = Instant.parse(dateStr)
        val now = Instant.now()
        val duration = Duration.between(instant, now)
        when {
            duration.toMinutes() < 1 -> "now"
            duration.toMinutes() < 60 -> "${duration.toMinutes()}m"
            duration.toHours() < 24 -> "${duration.toHours()}h"
            duration.toDays() < 7 -> "${duration.toDays()}d"
            else -> "${duration.toDays() / 7}w"
        }
    } catch (_: Exception) {
        ""
    }
}
