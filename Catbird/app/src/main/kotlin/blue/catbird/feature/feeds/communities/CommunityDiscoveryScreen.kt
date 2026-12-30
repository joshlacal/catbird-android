package blue.catbird.feature.feeds.communities

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.titleMediumEmphasizedStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommunityDiscoveryScreen(
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenPost: (String) -> Unit,
    viewModel: CommunityDiscoveryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val back = if (state.selected == null) onBack else viewModel::close
    BackHandler(enabled = state.selected != null, onBack = viewModel::close)
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.communities_title), style = expressiveTopAppBarTitleStyle()) },
            navigationIcon = {
                IconButton(onClick = back) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.communities_back))
                }
            },
        )
    }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
        ) {
            CommunityContent(
                state,
                viewModel::search,
                viewModel::open,
                viewModel::more,
                viewModel::moreMembers,
                viewModel::retry,
                onOpenProfile,
                onOpenPost,
            )
        }
    }
}

@Composable
internal fun CommunityContent(
    state: CommunityState,
    onSearch: (String) -> Unit,
    onSelect: (CommunitySummary) -> Unit,
    onMore: () -> Unit,
    onMoreMembers: () -> Unit,
    onRetry: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenPost: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val detailState = key(state.selected?.id) { rememberLazyListState() }
    LazyColumn(
        state = if (state.selected == null) listState else detailState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val selected = state.selected
        if (selected == null) {
            catalogEntries(state, onSearch, onSelect, onMore)
        } else {
            item(key = "summary") { CommunityHeader(state.detail?.summary ?: selected) }
            state.detail?.let { detail ->
                links(R.string.communities_posts, detail.posts, onOpenPost)
                links(R.string.communities_members, detail.members, onOpenProfile)
                if (detail.remainingMembers.isNotEmpty() && state.canLoadMore) {
                    item { CatalogAction(R.string.communities_more_members, onMoreMembers) }
                }
                if (detail.neighbors.isNotEmpty()) {
                    item { SectionTitle(R.string.communities_related) }
                    summaries(detail.neighbors, onSelect)
                }
            }
        }
        if (state.loading) item { LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
        state.error?.let { message ->
            item { Text(stringResource(message), color = MaterialTheme.colorScheme.onSurface) }
            if (message != R.string.communities_signed_out) item { CatalogAction(R.string.communities_retry, onRetry) }
        }
    }
}

private fun LazyListScope.catalogEntries(
    state: CommunityState,
    onSearch: (String) -> Unit,
    onSelect: (CommunitySummary) -> Unit,
    onMore: () -> Unit,
) {
    if (state.error != R.string.communities_signed_out) {
        item(key = "search") {
            OutlinedTextField(
                state.query,
                onSearch,
                Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.communities_search)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            )
        }
    }
    summaries(state.entries, onSelect)
    if (state.canLoadMore) {
        if (state.entries.isEmpty()) item { Text(stringResource(R.string.communities_empty)) }
        if (state.cursor != null) item { CatalogAction(R.string.communities_more, onMore) }
    }
}

private fun LazyListScope.summaries(
    entries: List<CommunitySummary>,
    select: (CommunitySummary) -> Unit,
) {
    items(entries, key = { "community-${it.id}" }) { summary ->
        CatalogRow(summary.title, summary.description) { select(summary) }
    }
}

private fun LazyListScope.links(
    title: Int,
    links: List<CommunityLink>,
    open: (String) -> Unit,
) {
    if (links.isNotEmpty()) {
        item { SectionTitle(title) }
        items(links, key = { it.key }) { CatalogRow(it.title, it.subtitle) { open(it.key) } }
    }
}

@Composable
private fun CommunityHeader(summary: CommunitySummary) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (summary.scene.isNotBlank()) Text(summary.scene, style = MaterialTheme.typography.labelLarge)
            Text(summary.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(summary.description, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun CatalogRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = titleMediumEmphasizedStyle())
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(label: Int) {
    Text(stringResource(label), Modifier.padding(top = 12.dp).semantics { heading() }, style = titleMediumEmphasizedStyle())
}

@Composable
private fun CatalogAction(
    label: Int,
    click: () -> Unit,
) {
    OutlinedButton(onClick = click, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(label))
    }
}
