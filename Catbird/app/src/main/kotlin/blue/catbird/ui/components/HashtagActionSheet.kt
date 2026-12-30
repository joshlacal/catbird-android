package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.adaptive.adaptiveSheetWidth
import blue.catbird.ui.richtext.HashtagUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HashtagActionSheet(
    tag: String,
    authorHandle: String?,
    isMuted: Boolean,
    onSeePosts: () -> Unit,
    onSeePostsByAuthor: () -> Unit,
    onPostWithTag: () -> Unit,
    onCopyTag: () -> Unit,
    onToggleMute: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val displayTag = HashtagUtils.displayTag(tag)
    val normalizedAuthor = HashtagUtils.normalizeAuthorHandle(authorHandle)

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .adaptiveSheetWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = displayTag,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .padding(horizontal = 4.dp)
                        .semantics { heading() },
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    HashtagActionRow(
                        icon = Icons.Outlined.Tag,
                        text = stringResource(R.string.hashtag_action_see_posts, displayTag),
                        onClick = {
                            onDismiss()
                            onSeePosts()
                        },
                    )

                    if (normalizedAuthor != null) {
                        HashtagActionDivider()
                        HashtagActionRow(
                            icon = Icons.Outlined.PersonSearch,
                            text = stringResource(R.string.hashtag_action_see_posts_by_author, displayTag, normalizedAuthor),
                            onClick = {
                                onDismiss()
                                onSeePostsByAuthor()
                            },
                        )
                    }

                    HashtagActionDivider()
                    HashtagActionRow(
                        icon = Icons.Outlined.Edit,
                        text = stringResource(R.string.hashtag_action_post_with, displayTag),
                        onClick = {
                            onDismiss()
                            onPostWithTag()
                        },
                    )

                    HashtagActionDivider()
                    HashtagActionRow(
                        icon = Icons.Outlined.ContentCopy,
                        text = stringResource(R.string.hashtag_action_copy, displayTag),
                        onClick = {
                            onDismiss()
                            onCopyTag()
                        },
                    )

                    HashtagActionDivider()
                    HashtagActionRow(
                        icon = if (isMuted) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff,
                        text =
                            if (isMuted) {
                                stringResource(R.string.hashtag_action_unmute, displayTag)
                            } else {
                                stringResource(R.string.hashtag_action_mute, displayTag)
                            },
                        onClick = {
                            onDismiss()
                            onToggleMute()
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun HashtagActionDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun HashtagActionRow(
    icon: ImageVector,
    text: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
