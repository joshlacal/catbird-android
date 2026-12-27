package blue.catbird.feature.chat.bluesky

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.BlueskyEmbedMediaThumbnail
import blue.catbird.domain.model.BlueskyMessageEmbed
import blue.catbird.ui.components.AvatarImage
import coil3.compose.AsyncImage
import java.net.URLEncoder
import java.util.Date

/**
 * Detects bsky.app post links and extracts the at:// record URI.
 */
object MessageEmbedDetector {
    private val POST_URL = Regex("""https?://(?:www\.)?bsky\.app/profile/([^/]+)/post/([A-Za-z0-9]+)""")

    fun detectPostUri(text: String): String? {
        val match = POST_URL.find(text) ?: return null
        val user = match.groupValues[1]
        val rkey = match.groupValues[2]
        return "at://$user/app.bsky.feed.post/$rkey"
    }
}

data class EmbeddedPostPreview(
    val uri: String,
    val cid: String,
    val authorDid: String,
    val authorHandle: String,
    val authorDisplayName: String?,
    val authorAvatarUrl: String?,
    val text: String,
    val mediaCount: Int,
    val indexedAt: Date,
    val labels: List<String>,
    val mediaThumbnails: List<BlueskyEmbedMediaThumbnail> = emptyList(),
)

/**
 * Preview card shown above the composer when an embed is staged.
 */
@Composable
fun StagedEmbedPreview(
    preview: EmbeddedPostPreview,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AvatarImage(
                avatarUrl = preview.authorAvatarUrl,
                displayName = preview.authorDisplayName ?: preview.authorHandle,
                size = 36.dp,
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preview.authorDisplayName ?: "@${preview.authorHandle}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (preview.text.isNotBlank()) {
                    Text(
                        text = preview.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (preview.mediaCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = pluralStringResource(R.plurals.chat_media_attachments_count, preview.mediaCount, preview.mediaCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove attachment",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Card rendered inside message bubbles for Bluesky DM embeds (posts with thumbnails,
 * feeds, lists, labelers, starter packs, group invites, and unavailable states).
 */
@Composable
fun MessageEmbedCard(
    embed: BlueskyMessageEmbed,
    onPostClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onFeedClick: (String) -> Unit = {},
    onListClick: (String) -> Unit = {},
    onLabelerClick: (String) -> Unit = {},
    onStarterPackClick: (String) -> Unit = {},
    onGroupInviteClick: (String) -> Unit = {},
) {
    when (embed) {
        is BlueskyMessageEmbed.Post -> {
            EmbedCardContainer(
                modifier = modifier.testTag("dm_embed_post"),
                onClick = { onPostClick(embed.uri) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AvatarImage(
                            avatarUrl = embed.authorAvatarUrl,
                            displayName = embed.authorDisplayName ?: embed.authorHandle,
                            size = 24.dp,
                        )
                        Column {
                            Text(
                                text = embed.authorDisplayName ?: "@${embed.authorHandle}",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "@${embed.authorHandle}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (embed.text.isNotBlank()) {
                        Text(
                            text = embed.text,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (embed.mediaThumbnails.isNotEmpty()) {
                        PostMediaThumbnailStrip(
                            thumbnails = embed.mediaThumbnails,
                            totalMediaCount = maxOf(embed.mediaCount, embed.mediaThumbnails.size),
                        )
                    } else if (embed.mediaCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = pluralStringResource(R.plurals.chat_media_attachments_count, embed.mediaCount, embed.mediaCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }

        is BlueskyMessageEmbed.Feed -> {
            RichRecordCard(
                title = embed.displayName,
                subtitle =
                    buildString {
                        append("Feed by @${embed.creatorHandle}")
                        embed.likeCount?.takeIf { it > 0 }?.let { append(" · $it likes") }
                    },
                description = embed.description,
                avatarUrl = embed.avatarUrl,
                fallbackIcon = Icons.Default.DynamicFeed,
                onClick = { onFeedClick(embed.uri) },
                modifier = modifier.testTag("dm_embed_feed"),
            )
        }

        is BlueskyMessageEmbed.ListRecord -> {
            val kindLabel = if (embed.purpose.endsWith("#modlist")) "Moderation list" else "List"
            RichRecordCard(
                title = embed.name,
                subtitle =
                    buildString {
                        append("$kindLabel by @${embed.creatorHandle}")
                        embed.listItemCount?.takeIf { it > 0 }?.let { append(" · $it members") }
                    },
                description = embed.description,
                avatarUrl = embed.avatarUrl,
                fallbackIcon = Icons.AutoMirrored.Filled.List,
                onClick = { onListClick(embed.uri) },
                modifier = modifier.testTag("dm_embed_list"),
            )
        }

        is BlueskyMessageEmbed.Labeler -> {
            RichRecordCard(
                title = embed.creatorDisplayName?.takeIf { it.isNotBlank() } ?: "@${embed.creatorHandle}",
                subtitle =
                    buildString {
                        append("Labeler · @${embed.creatorHandle}")
                        embed.likeCount?.takeIf { it > 0 }?.let { append(" · $it likes") }
                    },
                description = embed.description,
                avatarUrl = embed.avatarUrl,
                fallbackIcon = Icons.Default.VerifiedUser,
                onClick = { onLabelerClick(embed.creatorDid) },
                modifier = modifier.testTag("dm_embed_labeler"),
            )
        }

        is BlueskyMessageEmbed.StarterPack -> {
            RichRecordCard(
                title = embed.name,
                subtitle =
                    buildString {
                        append("Starter pack by @${embed.creatorHandle}")
                        embed.joinedAllTimeCount?.takeIf { it > 0 }?.let { append(" · $it joined") }
                    },
                description = embed.description,
                avatarUrl = null,
                fallbackIcon = Icons.Default.Groups,
                onClick = { onStarterPackClick(embed.uri) },
                modifier = modifier.testTag("dm_embed_starter_pack"),
            )
        }

        is BlueskyMessageEmbed.GroupInvite -> {
            val code = embed.code?.takeIf { it.isNotBlank() }
            if (embed.isAvailable && code != null) {
                val url = "https://bsky.app/chat/${URLEncoder.encode(code, "UTF-8")}"
                val subtitle =
                    if (embed.memberCount != null && embed.memberLimit != null) {
                        "Group invite · ${embed.memberCount} of ${embed.memberLimit} members"
                    } else {
                        "Group invite"
                    }
                RichRecordCard(
                    title = embed.name?.takeIf { it.isNotBlank() } ?: "Group Chat",
                    subtitle = subtitle,
                    description = null,
                    avatarUrl = null,
                    fallbackIcon = Icons.Default.Group,
                    onClick = { onGroupInviteClick(url) },
                    modifier = modifier.testTag("dm_embed_group_invite"),
                )
            } else {
                StubCard(
                    icon = Icons.Default.RemoveCircleOutline,
                    text = "This invite is no longer available",
                    modifier = modifier.testTag("dm_embed_group_invite_unavailable"),
                )
            }
        }

        is BlueskyMessageEmbed.NotFound -> {
            StubCard(
                icon = Icons.Default.RemoveCircleOutline,
                text = "Deleted post",
                modifier = modifier,
            )
        }

        is BlueskyMessageEmbed.Blocked -> {
            StubCard(
                icon = Icons.Default.Lock,
                text = "Blocked post",
                modifier = modifier,
            )
        }

        is BlueskyMessageEmbed.Unsupported -> {
            StubCard(
                icon = Icons.Default.RemoveCircleOutline,
                text = "Unsupported attachment",
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun EmbedCardContainer(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(10.dp),
    ) {
        content()
    }
}

@Composable
private fun RichRecordCard(
    title: String,
    subtitle: String,
    description: String?,
    avatarUrl: String?,
    fallbackIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EmbedCardContainer(onClick = onClick, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!avatarUrl.isNullOrBlank()) {
                    AvatarImage(
                        avatarUrl = avatarUrl,
                        displayName = title,
                        size = 32.dp,
                    )
                } else {
                    Box(
                        modifier =
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = fallbackIcon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PostMediaThumbnailStrip(
    thumbnails: List<BlueskyEmbedMediaThumbnail>,
    totalMediaCount: Int,
) {
    val visible = thumbnails.take(4)
    val overflowCount = (totalMediaCount - visible.size).coerceAtLeast(0)
    val tileHeight = if (visible.size == 1) 140.dp else 88.dp

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("dm_embed_media_strip"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        visible.forEachIndexed { index, item ->
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(tileHeight)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = item.thumbUrl,
                    contentDescription = item.alt ?: if (item.isVideo) "Video attachment" else "Image attachment",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (item.isVideo) {
                    Box(
                        modifier =
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.6f))
                                .testTag("dm_embed_video_badge"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (index == visible.lastIndex && overflowCount > 0) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.55f))
                                .testTag("dm_embed_overflow_badge"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "+$overflowCount",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StubCard(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.4f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
