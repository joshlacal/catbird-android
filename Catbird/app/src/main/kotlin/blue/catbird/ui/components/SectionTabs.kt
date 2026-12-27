package blue.catbird.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdMotion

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
    tabSpacing: Dp = 3.dp,
    trailing: (@Composable () -> Unit)? = null,
) {
    val selectedIndex = tabs.indexOf(selected)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceAtLeast(0))
    LaunchedEffect(selected, tabs) {
        val visible = state.layoutInfo.visibleItemsInfo
        if (selectedIndex >= 0 && visible.isNotEmpty() && visible.none { it.index == selectedIndex }) {
            state.animateScrollToItem(selectedIndex)
        }
    }

    LazyRow(
        state = state,
        modifier = modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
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
                        .clip(shape)
                        .background(container)
                        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(tab) })
                        .semantics { if (showUnread) stateDescription = "Unread" }
                        .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                        .padding(horizontal = 17.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label(tab),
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
