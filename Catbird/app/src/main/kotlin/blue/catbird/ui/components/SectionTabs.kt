package blue.catbird.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdMotion
import kotlinx.coroutines.flow.first

/** A scrollable group of related views. The selected tab can be pressed again. */
@Composable
internal fun <T : Enum<T>> SectionTabs(
    tabs: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    unreadTab: T? = null,
    unreadTabs: Set<T> = emptySet(),
    tabSpacing: Dp = 8.dp,
    trailing: (@Composable () -> Unit)? = null,
) {
    val selectedIndex = tabs.indexOf(selected)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceAtLeast(0))
    val labels = tabs.map(label)
    var reselected by remember { mutableIntStateOf(0) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val edge = 16.dp
        val maxTabWidth = (maxWidth - edge * 2).coerceAtLeast(64.dp)
        // Only reveal on a selection or geometry change. Browsing other tabs must not snap back.
        LaunchedEffect(
            selectedIndex,
            tabs,
            labels,
            unreadTab,
            unreadTabs,
            trailing != null,
            reselected,
            maxTabWidth,
            tabSpacing,
            LocalDensity.current,
            LocalLayoutDirection.current,
            MaterialTheme.typography.labelLarge,
        ) {
            if (selectedIndex >= 0) state.revealTab(selectedIndex)
        }

        LazyRow(
            state = state,
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            contentPadding = PaddingValues(horizontal = edge, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(tabSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(tabs, key = { _, tab -> tab.name }) { index, tab ->
                val active = selected == tab
                val showUnread = (unreadTab == tab || tab in unreadTabs) && !active
                val scheme = MaterialTheme.colorScheme
                val container = if (active) scheme.primary else scheme.surfaceContainerHigh
                val ink = if (active) scheme.onPrimary else scheme.onSurfaceVariant
                val startRadius by animateDpAsState(
                    if (active || index == 0) 24.dp else 7.dp,
                    animationSpec = CatbirdMotion.spatialFast(),
                    label = "Tab start corner",
                )
                val endRadius by animateDpAsState(
                    if (active || index == tabs.lastIndex) 24.dp else 7.dp,
                    animationSpec = CatbirdMotion.spatialFast(),
                    label = "Tab end corner",
                )
                val shape = RoundedCornerShape(startRadius, endRadius, endRadius, startRadius)
                Row(
                    modifier =
                        Modifier
                            .widthIn(max = maxTabWidth)
                            .clip(shape)
                            .background(container)
                            .selectable(
                                selected = active,
                                role = Role.Tab,
                                onClick = {
                                    if (active) reselected++
                                    onSelect(tab)
                                },
                            ).semantics { if (showUnread) stateDescription = "Unread" }
                            .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                            .padding(horizontal = 17.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = labels[index],
                        modifier = Modifier.weight(1f, fill = false),
                        color = ink,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                    if (showUnread) {
                        Box(Modifier.size(8.dp).background(scheme.primary, CircleShape))
                    }
                }
            }
            if (trailing != null) {
                item { Box(Modifier.padding(start = 8.dp)) { trailing() } }
            }
        }
    }
}

private suspend fun LazyListState.revealTab(index: Int) {
    // Wait for the new label and font weight to be measured and for any drag or fling to finish.
    withFrameNanos { }
    snapshotFlow { !isScrollInProgress && layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        scrollToItem(index)
        return
    }
    // LazyRow offsets are relative to the logical start, including in RTL.
    val start = layout.viewportStartOffset + layout.beforeContentPadding
    val end = layout.viewportEndOffset - layout.afterContentPadding
    val delta =
        when {
            item.offset < start || item.size > end - start -> item.offset - start
            item.offset + item.size > end -> item.offset + item.size - end
            else -> 0
        }
    if (delta != 0) scrollBy(delta.toFloat())
}
