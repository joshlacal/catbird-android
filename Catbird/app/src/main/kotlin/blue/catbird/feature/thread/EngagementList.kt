package blue.catbird.feature.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.theme.expressiveTopAppBarTitleStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> EngagementList(
    kind: EngagementKind,
    state: EngagementUiState<T>,
    viewModel: PostEngagementViewModel,
    onBack: () -> Unit,
    key: (T) -> String,
    snackbarHost: @Composable () -> Unit = {},
    row: @Composable (T) -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(viewModel, kind) { viewModel.loadInitial(kind) }
    val nearEnd by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index
            last != null && last >= layout.totalItemsCount - 5
        }
    }
    // Some quote pages have no visible posts after moderation. Their cursor still matters.
    val needsPage = state.items.isEmpty() || nearEnd
    val loading = state.isLoading || state.isLoadingMore
    val canLoadMore = state.cursor != null && state.error == null && !loading
    LaunchedEffect(needsPage, state.cursor, canLoadMore) {
        if (needsPage && canLoadMore) {
            viewModel.loadMore(kind)
        }
    }

    Scaffold(
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(kind.title), style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.engagement_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = if (state.items.isEmpty()) Arrangement.Center else Arrangement.Top,
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(state.items, key = key) { row(it) }
            if (state.error != null || loading || state.items.isEmpty()) {
                item {
                    EngagementStatus(kind, state) {
                        if (state.cursor == null) viewModel.refresh(kind) else viewModel.loadMore(kind)
                    }
                }
            }
        }
    }
}

@Composable
private fun EngagementStatus(
    kind: EngagementKind,
    state: EngagementUiState<*>,
    retry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            state.error != null -> {
                Text(
                    text = stringResource(if (state.cursor == null) R.string.engagement_failed else kind.pageFailure),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                )
                FilledTonalButton(onClick = retry, shape = CircleShape, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.engagement_retry))
                }
            }
            state.isLoading || state.isLoadingMore || state.cursor != null -> CircularProgressIndicator()
            else ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Text(
                        text = stringResource(kind.emptyMessage),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        textAlign = TextAlign.Center,
                    )
                }
        }
    }
}
