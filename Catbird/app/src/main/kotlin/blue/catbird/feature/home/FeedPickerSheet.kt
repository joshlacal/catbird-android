package blue.catbird.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.ui.components.AvatarImage

@Composable
fun FeedPickerDrawerContent(
    savedFeeds: List<SavedFeed> = emptyList(),
    currentFeedUri: String? = null,
    onFeedSelected: (SavedFeed?) -> Unit = {},
    onDiscoverFeeds: () -> Unit = {},
    pinnedFeedInfos: List<FeedSourceInfo> = emptyList(),
    unpinnedFeedInfos: List<FeedSourceInfo> = emptyList(),
    selectedPinnedIndex: Int = 0,
    onPinnedFeedInfoSelected: ((Int, FeedSourceInfo) -> Unit)? = null,
    onUnpinnedFeedInfoSelected: ((FeedSourceInfo) -> Unit)? = null,
    onTogglePin: ((SavedFeed) -> Unit)? = null,
    onManageFeeds: () -> Unit = {},
    onNavigateToBookmarks: () -> Unit = {},
    onNavigateToCircles: (() -> Unit)? = null,
    onNavigateToLists: () -> Unit = {},
    onNavigateToProfile: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val resolvedPinned: List<FeedSourceInfo> =
        if (pinnedFeedInfos.isNotEmpty()) {
            pinnedFeedInfos
        } else {
            savedFeeds.filter { it.pinned }.map { sf ->
                FeedSourceInfo(
                    savedFeed = sf,
                    descriptor =
                        if (sf.type == SavedFeedType.TIMELINE) {
                            FeedDescriptor.Following
                        } else {
                            FeedDescriptor.Feedgen(sf.value)
                        },
                    uri = if (sf.type == SavedFeedType.TIMELINE) "" else sf.value,
                    displayName =
                        if (sf.type == SavedFeedType.TIMELINE) {
                            "Following"
                        } else {
                            sf.value.substringAfterLast('/')
                        },
                    avatarUrl = null,
                    creatorDid = null,
                    creatorHandle = null,
                    likeCount = null,
                    acceptsInteractions = false,
                    generatorDid = null,
                    contentMode = null,
                )
            }
        }

    val resolvedUnpinned: List<FeedSourceInfo> =
        if (unpinnedFeedInfos.isNotEmpty()) {
            unpinnedFeedInfos
        } else {
            savedFeeds.filter { !it.pinned }.map { sf ->
                FeedSourceInfo(
                    savedFeed = sf,
                    descriptor = FeedDescriptor.Feedgen(sf.value),
                    uri = sf.value,
                    displayName = sf.value.substringAfterLast('/'),
                    avatarUrl = null,
                    creatorDid = null,
                    creatorHandle = null,
                    likeCount = null,
                    acceptsInteractions = false,
                    generatorDid = null,
                    contentMode = null,
                )
            }
        }

    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .padding(top = 2.dp),
    ) {
        // M3 Expressive Hero Header
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
        ) {
            Text(
                text = "Your Feeds",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Switch timelines or customize your home bar",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(onClick = onDiscoverFeeds)
                            .heightIn(min = 48.dp),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Discover",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .clickable(onClick = onManageFeeds)
                            .heightIn(min = 48.dp),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Manage",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 1.dp),
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (onNavigateToCircles != null) {
                item(key = "circles") {
                    DrawerShortcutPill(
                        icon = Icons.Default.Groups,
                        label = stringResource(R.string.circle_list_title),
                        onClick = onNavigateToCircles,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (resolvedPinned.isNotEmpty()) {
                item(key = "section_pinned") {
                    Text(
                        text = "PINNED TO HOME",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }

                items(
                    count = resolvedPinned.size,
                    key = { index ->
                        val info = resolvedPinned[index]
                        info.savedFeed?.id ?: "pinned_${info.descriptor.key}_$index"
                    },
                ) { index ->
                    val info = resolvedPinned[index]
                    val isSelected =
                        if (onPinnedFeedInfoSelected != null) {
                            index == selectedPinnedIndex
                        } else {
                            (info.uri.isEmpty() && currentFeedUri == null) || info.uri == currentFeedUri
                        }
                    ExpressiveFeedDrawerRow(
                        info = info,
                        selected = isSelected,
                        isPinned = true,
                        onClick = {
                            if (onPinnedFeedInfoSelected != null) {
                                onPinnedFeedInfoSelected(index, info)
                            } else {
                                onFeedSelected(info.savedFeed)
                            }
                        },
                        onTogglePin =
                            info.savedFeed
                                ?.takeIf {
                                    it.type != SavedFeedType.TIMELINE && onTogglePin != null
                                }?.let { sf -> { onTogglePin?.invoke(sf) } },
                    )
                }
            }

            if (resolvedUnpinned.isNotEmpty()) {
                item(key = "section_saved") {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "SAVED FEEDS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }

                items(
                    items = resolvedUnpinned,
                    key = { info -> info.savedFeed?.id ?: "saved_${info.descriptor.key}" },
                ) { info ->
                    val isSelected = info.uri.isNotEmpty() && info.uri == currentFeedUri
                    ExpressiveFeedDrawerRow(
                        info = info,
                        selected = isSelected,
                        isPinned = false,
                        onClick = {
                            if (onUnpinnedFeedInfoSelected != null) {
                                onUnpinnedFeedInfoSelected(info)
                            } else {
                                onFeedSelected(info.savedFeed)
                            }
                        },
                        onTogglePin =
                            info.savedFeed?.takeIf { onTogglePin != null }?.let { sf ->
                                { onTogglePin?.invoke(sf) }
                            },
                    )
                }
            }
        }

        // Persistent docked M3 Expressive Quick Access footer
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 1.dp),
        )
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "QUICK ACCESS",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DrawerShortcutPill(
                    icon = Icons.Default.BookmarkBorder,
                    label = "Saved",
                    onClick = onNavigateToBookmarks,
                    modifier = Modifier.weight(1f),
                )
                DrawerShortcutPill(
                    icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                    label = "Lists",
                    onClick = onNavigateToLists,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DrawerShortcutPill(
                    icon = Icons.Default.PersonOutline,
                    label = "Profile",
                    onClick = onNavigateToProfile,
                    modifier = Modifier.weight(1f),
                )
                DrawerShortcutPill(
                    icon = Icons.Default.Settings,
                    label = "Settings",
                    onClick = onNavigateToSettings,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DrawerShortcutPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f),
        modifier =
            modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .heightIn(min = 48.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ExpressiveFeedDrawerRow(
    info: FeedSourceInfo,
    selected: Boolean,
    isPinned: Boolean,
    onClick: () -> Unit,
    onTogglePin: (() -> Unit)? = null,
) {
    val containerColor =
        if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f)
        }
    val contentColor =
        if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    val subtitleColor =
        if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .heightIn(min = 48.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!info.avatarUrl.isNullOrBlank()) {
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp)),
                ) {
                    AvatarImage(
                        avatarUrl = info.avatarUrl,
                        displayName = info.displayName,
                        size = 32.dp,
                    )
                }
            } else {
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Tag,
                        contentDescription = null,
                        tint =
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = info.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle =
                    when {
                        info.descriptor is FeedDescriptor.Following -> "Chronological timeline"
                        !info.creatorHandle.isNullOrBlank() -> "by @${info.creatorHandle}"
                        info.descriptor is FeedDescriptor.ListFeed -> "Curated list"
                        else -> null
                    }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (onTogglePin != null) {
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onTogglePin),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (isPinned) "Unpin ${info.displayName}" else "Pin ${info.displayName}",
                        tint =
                            if (isPinned) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
