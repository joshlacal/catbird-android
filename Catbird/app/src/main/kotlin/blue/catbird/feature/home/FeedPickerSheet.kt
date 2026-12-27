package blue.catbird.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.ui.components.AvatarImage
import kotlin.math.ceil

private val DrawerActionGap = 8.dp
private val DrawerPillHorizontalPadding = 12.dp
private val DrawerPillIconSize = 16.dp
private val DrawerPillIconGap = 6.dp
private val DrawerPillFitSafetyBuffer = 4.dp
private val DrawerDockedMinHeight = 520.dp

private data class DrawerAction(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val iconTint: Color,
)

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

    val circlesLabel = stringResource(R.string.circle_list_title)

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxHeight()
                .padding(top = 2.dp),
    ) {
        if (maxHeight < DrawerDockedMinHeight) {
            LazyColumn(
                modifier = Modifier.fillMaxHeight(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(DrawerActionGap),
            ) {
                item(key = "header") {
                    FeedDrawerHeader(
                        onDiscoverFeeds = onDiscoverFeeds,
                        onManageFeeds = onManageFeeds,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                item(key = "header_divider") {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                feedDrawerListItems(
                    circlesLabel = circlesLabel,
                    onNavigateToCircles = onNavigateToCircles,
                    resolvedPinned = resolvedPinned,
                    resolvedUnpinned = resolvedUnpinned,
                    currentFeedUri = currentFeedUri,
                    selectedPinnedIndex = selectedPinnedIndex,
                    onPinnedFeedInfoSelected = onPinnedFeedInfoSelected,
                    onUnpinnedFeedInfoSelected = onUnpinnedFeedInfoSelected,
                    onFeedSelected = onFeedSelected,
                    onTogglePin = onTogglePin,
                )
                item(key = "footer_divider") {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                item(key = "footer") {
                    FeedDrawerQuickAccess(
                        onNavigateToBookmarks = onNavigateToBookmarks,
                        onNavigateToLists = onNavigateToLists,
                        onNavigateToProfile = onNavigateToProfile,
                        onNavigateToSettings = onNavigateToSettings,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxHeight()) {
                FeedDrawerHeader(
                    onDiscoverFeeds = onDiscoverFeeds,
                    onManageFeeds = onManageFeeds,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 8.dp),
                )

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(DrawerActionGap),
                ) {
                    feedDrawerListItems(
                        circlesLabel = circlesLabel,
                        onNavigateToCircles = onNavigateToCircles,
                        resolvedPinned = resolvedPinned,
                        resolvedUnpinned = resolvedUnpinned,
                        currentFeedUri = currentFeedUri,
                        selectedPinnedIndex = selectedPinnedIndex,
                        onPinnedFeedInfoSelected = onPinnedFeedInfoSelected,
                        onUnpinnedFeedInfoSelected = onUnpinnedFeedInfoSelected,
                        onFeedSelected = onFeedSelected,
                        onTogglePin = onTogglePin,
                    )
                }

                // Persistent docked M3 Expressive Quick Access footer
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                FeedDrawerQuickAccess(
                    onNavigateToBookmarks = onNavigateToBookmarks,
                    onNavigateToLists = onNavigateToLists,
                    onNavigateToProfile = onNavigateToProfile,
                    onNavigateToSettings = onNavigateToSettings,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private fun LazyListScope.feedDrawerListItems(
    circlesLabel: String,
    onNavigateToCircles: (() -> Unit)?,
    resolvedPinned: List<FeedSourceInfo>,
    resolvedUnpinned: List<FeedSourceInfo>,
    currentFeedUri: String?,
    selectedPinnedIndex: Int,
    onPinnedFeedInfoSelected: ((Int, FeedSourceInfo) -> Unit)?,
    onUnpinnedFeedInfoSelected: ((FeedSourceInfo) -> Unit)?,
    onFeedSelected: (SavedFeed?) -> Unit,
    onTogglePin: ((SavedFeed) -> Unit)?,
) {
    if (onNavigateToCircles != null) {
        item(key = "circles") {
            DrawerShortcutPill(
                icon = Icons.Default.Groups,
                label = circlesLabel,
                onClick = onNavigateToCircles,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (resolvedPinned.isNotEmpty()) {
        feedDrawerPinnedSection(
            resolvedPinned = resolvedPinned,
            currentFeedUri = currentFeedUri,
            selectedPinnedIndex = selectedPinnedIndex,
            onPinnedFeedInfoSelected = onPinnedFeedInfoSelected,
            onFeedSelected = onFeedSelected,
            onTogglePin = onTogglePin,
        )
    }
    if (resolvedUnpinned.isNotEmpty()) {
        feedDrawerSavedSection(
            resolvedUnpinned = resolvedUnpinned,
            currentFeedUri = currentFeedUri,
            onUnpinnedFeedInfoSelected = onUnpinnedFeedInfoSelected,
            onFeedSelected = onFeedSelected,
            onTogglePin = onTogglePin,
        )
    }
}

private fun LazyListScope.feedDrawerPinnedSection(
    resolvedPinned: List<FeedSourceInfo>,
    currentFeedUri: String?,
    selectedPinnedIndex: Int,
    onPinnedFeedInfoSelected: ((Int, FeedSourceInfo) -> Unit)?,
    onFeedSelected: (SavedFeed?) -> Unit,
    onTogglePin: ((SavedFeed) -> Unit)?,
) {
    item(key = "section_pinned") {
        Text(
            text = stringResource(R.string.feed_pinned_to_home),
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
                    ?.takeIf { it.type != SavedFeedType.TIMELINE && onTogglePin != null }
                    ?.let { sf -> { onTogglePin?.invoke(sf) } },
        )
    }
}

private fun LazyListScope.feedDrawerSavedSection(
    resolvedUnpinned: List<FeedSourceInfo>,
    currentFeedUri: String?,
    onUnpinnedFeedInfoSelected: ((FeedSourceInfo) -> Unit)?,
    onFeedSelected: (SavedFeed?) -> Unit,
    onTogglePin: ((SavedFeed) -> Unit)?,
) {
    item(key = "section_saved") {
        Text(
            text = stringResource(R.string.feed_saved_feeds),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp),
        )
    }
    items(
        items = resolvedUnpinned,
        key = { info -> info.savedFeed?.id ?: "saved_${info.descriptor.key}" },
    ) { info ->
        ExpressiveFeedDrawerRow(
            info = info,
            selected = info.uri.isNotEmpty() && info.uri == currentFeedUri,
            isPinned = false,
            onClick = {
                if (onUnpinnedFeedInfoSelected != null) {
                    onUnpinnedFeedInfoSelected(info)
                } else {
                    onFeedSelected(info.savedFeed)
                }
            },
            onTogglePin =
                info.savedFeed
                    ?.takeIf { onTogglePin != null }
                    ?.let { sf -> { onTogglePin?.invoke(sf) } },
        )
    }
}

@Composable
private fun FeedDrawerHeader(
    onDiscoverFeeds: () -> Unit,
    onManageFeeds: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.feed_your_feeds),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.feed_switch_timelines_or_customize_your_home),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(DrawerActionGap))
        AdaptiveDrawerActionPair(
            first =
                DrawerAction(
                    icon = Icons.Default.Explore,
                    label = "Discover",
                    onClick = onDiscoverFeeds,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            second =
                DrawerAction(
                    icon = Icons.Default.Tune,
                    label = "Manage",
                    onClick = onManageFeeds,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                ),
        )
    }
}

@Composable
private fun FeedDrawerQuickAccess(
    onNavigateToBookmarks: () -> Unit,
    onNavigateToLists: () -> Unit,
    onNavigateToProfile: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shortcutShape = RoundedCornerShape(14.dp)
    val containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f)
    val contentColor = MaterialTheme.colorScheme.onSurface
    val iconTint = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(DrawerActionGap),
    ) {
        Text(
            text = stringResource(R.string.feed_quick_access),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        AdaptiveDrawerActionPair(
            first =
                DrawerAction(
                    icon = Icons.Default.BookmarkBorder,
                    label = "Saved",
                    onClick = onNavigateToBookmarks,
                    shape = shortcutShape,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    iconTint = iconTint,
                ),
            second =
                DrawerAction(
                    icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                    label = "Lists",
                    onClick = onNavigateToLists,
                    shape = shortcutShape,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    iconTint = iconTint,
                ),
        )
        AdaptiveDrawerActionPair(
            first =
                DrawerAction(
                    icon = Icons.Default.PersonOutline,
                    label = "Profile",
                    onClick = onNavigateToProfile,
                    shape = shortcutShape,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    iconTint = iconTint,
                ),
            second =
                DrawerAction(
                    icon = Icons.Default.Settings,
                    label = "Settings",
                    onClick = onNavigateToSettings,
                    shape = shortcutShape,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    iconTint = iconTint,
                ),
        )
    }
}

@Composable
private fun AdaptiveDrawerActionPair(
    first: DrawerAction,
    second: DrawerAction,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = LocalTextStyle.current.merge(MaterialTheme.typography.labelLarge).copy(fontWeight = FontWeight.SemiBold)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fitsSideBySide =
            remember(first.label, second.label, labelStyle, maxWidth, density) {
                val halfColumnPx =
                    with(density) {
                        ((maxWidth - DrawerActionGap) / 2f).coerceAtLeast(0.dp).roundToPx()
                    }
                val chromePx =
                    with(density) {
                        (
                            DrawerPillHorizontalPadding * 2 +
                                DrawerPillIconSize +
                                DrawerPillIconGap +
                                DrawerPillFitSafetyBuffer
                        ).roundToPx()
                    }
                val availableTextPx = (halfColumnPx - chromePx).coerceAtLeast(0)
                if (availableTextPx <= 0) {
                    false
                } else {
                    val firstLayout =
                        textMeasurer.measure(
                            text = first.label,
                            style = labelStyle,
                            maxLines = 1,
                            softWrap = false,
                        )
                    val secondLayout =
                        textMeasurer.measure(
                            text = second.label,
                            style = labelStyle,
                            maxLines = 1,
                            softWrap = false,
                        )
                    val firstNeeded = ceil(maxOf(firstLayout.size.width.toFloat(), firstLayout.multiParagraph.maxIntrinsicWidth)).toInt()
                    val secondNeeded =
                        ceil(maxOf(secondLayout.size.width.toFloat(), secondLayout.multiParagraph.maxIntrinsicWidth)).toInt()
                    maxOf(firstNeeded, secondNeeded) <= availableTextPx
                }
            }

        if (fitsSideBySide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DrawerActionGap),
            ) {
                DrawerActionPill(action = first, modifier = Modifier.weight(1f))
                DrawerActionPill(action = second, modifier = Modifier.weight(1f))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DrawerActionGap),
            ) {
                DrawerActionPill(action = first, modifier = Modifier.fillMaxWidth())
                DrawerActionPill(action = second, modifier = Modifier.fillMaxWidth())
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
    DrawerActionPill(
        action =
            DrawerAction(
                icon = icon,
                label = label,
                onClick = onClick,
                shape = RoundedCornerShape(14.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                iconTint = MaterialTheme.colorScheme.primary,
            ),
        modifier = modifier,
    )
}

@Composable
private fun DrawerActionPill(
    action: DrawerAction,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = action.shape,
        color = action.containerColor,
        contentColor = action.contentColor,
        modifier =
            modifier
                .clip(action.shape)
                .clickable(role = Role.Button, onClick = action.onClick)
                .heightIn(min = 48.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DrawerPillHorizontalPadding, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                tint = action.iconTint,
                modifier = Modifier.size(DrawerPillIconSize),
            )
            Spacer(modifier = Modifier.width(DrawerPillIconGap))
            Text(
                text = action.label,
                style = LocalTextStyle.current.merge(MaterialTheme.typography.labelLarge).copy(fontWeight = FontWeight.SemiBold),
                color = action.contentColor,
                maxLines = 2,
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
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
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
                    maxLines = 2,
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
                Spacer(modifier = Modifier.width(DrawerActionGap))
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onTogglePin),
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
