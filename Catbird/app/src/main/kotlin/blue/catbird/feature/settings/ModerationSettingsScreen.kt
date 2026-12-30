package blue.catbird.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.error.UiError
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdInlineErrorBanner
import blue.catbird.ui.components.CatbirdPullToRefreshBox
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.insets.CatbirdWindowInsets

@Composable
fun MutedAccountsScreen(
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit = {},
    showBackButton: Boolean = true,
    viewModel: ModerationSettingsViewModel = hiltViewModel(),
) {
    ModerationAccountsScreen(
        tab = ModerationTab.MUTED,
        title = stringResource(R.string.settings_detail_muted_accounts),
        description = stringResource(R.string.settings_detail_muted_accounts_have_their_posts_removed),
        emptyText = stringResource(R.string.settings_detail_no_muted_accounts),
        actionText = "Unmute",
        onRetry = { viewModel.loadMuted(reset = true) },
        onRefresh = viewModel::refreshMuted,
        onLoadMore = viewModel::loadMoreMuted,
        onAction = viewModel::unmute,
        onBack = onBack,
        onNavigateToProfile = onNavigateToProfile,
        showBackButton = showBackButton,
        viewModel = viewModel,
    )
}

@Composable
fun BlockedAccountsScreen(
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit = {},
    showBackButton: Boolean = true,
    viewModel: ModerationSettingsViewModel = hiltViewModel(),
) {
    ModerationAccountsScreen(
        tab = ModerationTab.BLOCKED,
        title = stringResource(R.string.settings_detail_blocked_accounts),
        description = stringResource(R.string.settings_detail_blocked_accounts_cannot_reply_in_your),
        emptyText = stringResource(R.string.settings_detail_no_blocked_accounts),
        actionText = "Unblock",
        onRetry = { viewModel.loadBlocked(reset = true) },
        onRefresh = viewModel::refreshBlocked,
        onLoadMore = viewModel::loadMoreBlocked,
        onAction = viewModel::unblock,
        onBack = onBack,
        onNavigateToProfile = onNavigateToProfile,
        showBackButton = showBackButton,
        viewModel = viewModel,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModerationAccountsScreen(
    tab: ModerationTab,
    title: String,
    description: String,
    emptyText: String,
    actionText: String,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onAction: (ModerationProfile) -> Unit,
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    showBackButton: Boolean,
    viewModel: ModerationSettingsViewModel,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val tabState = uiState.forTab(tab)

    LaunchedEffect(tab) {
        viewModel.onTabSelected(tab)
    }

    LaunchedEffect(uiState.actionError) {
        uiState.actionError?.let { error ->
            snackbarHostState.showSnackbar(error)
            viewModel.dismissError()
        }
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            CatbirdTopAppBar(
                title = title,
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            HorizontalDivider()

            CatbirdPullToRefreshBox(
                isRefreshing = tabState.isRefreshing,
                onRefresh = onRefresh,
                isInitialLoading = tabState.isLoading && tabState.profiles.isEmpty(),
                modifier = Modifier.fillMaxSize(),
            ) {
                ModerationAccountList(
                    profiles = tabState.profiles,
                    isLoading = tabState.isLoading,
                    isLoadingMore = tabState.isLoadingMore,
                    loadError = tabState.loadError,
                    loadMoreError = tabState.loadMoreError,
                    emptyText = emptyText,
                    actionText = actionText,
                    onRetry = onRetry,
                    onRefresh = onRefresh,
                    onDismissLoadError = { viewModel.dismissLoadError(tab) },
                    onLoadMore = onLoadMore,
                    onAction = onAction,
                    onNavigateToProfile = onNavigateToProfile,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private data class ModerationTabState(
    val profiles: List<ModerationProfile>,
    val isLoading: Boolean,
    val isRefreshing: Boolean,
    val isLoadingMore: Boolean,
    val loadError: UiError?,
    val loadMoreError: UiError?,
)

private fun ModerationSettingsUiState.forTab(tab: ModerationTab): ModerationTabState =
    when (tab) {
        ModerationTab.MUTED ->
            ModerationTabState(
                profiles = mutedAccounts,
                isLoading = isMutedLoading,
                isRefreshing = isMutedRefreshing,
                isLoadingMore = isMutedLoadingMore,
                loadError = mutedLoadError,
                loadMoreError = mutedLoadMoreError,
            )
        ModerationTab.BLOCKED ->
            ModerationTabState(
                profiles = blockedAccounts,
                isLoading = isBlockedLoading,
                isRefreshing = isBlockedRefreshing,
                isLoadingMore = isBlockedLoadingMore,
                loadError = blockedLoadError,
                loadMoreError = blockedLoadMoreError,
            )
    }

@Composable
private fun ModerationAccountList(
    profiles: List<ModerationProfile>,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    loadError: UiError?,
    loadMoreError: UiError?,
    emptyText: String,
    actionText: String,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onDismissLoadError: () -> Unit,
    onLoadMore: () -> Unit,
    onAction: (ModerationProfile) -> Unit,
    onNavigateToProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        isLoading && profiles.isEmpty() -> {
            Box(modifier = modifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        loadError != null && profiles.isEmpty() -> {
            Box(
                modifier = modifier.verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center,
            ) {
                CatbirdErrorState(
                    error = loadError,
                    onRetry = onRetry,
                )
            }
        }
        profiles.isEmpty() -> {
            Box(
                modifier = modifier.verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        else -> {
            ModerationPopulatedList(
                profiles = profiles,
                isLoadingMore = isLoadingMore,
                loadError = loadError,
                loadMoreError = loadMoreError,
                actionText = actionText,
                onRefresh = onRefresh,
                onDismissLoadError = onDismissLoadError,
                onLoadMore = onLoadMore,
                onAction = onAction,
                onNavigateToProfile = onNavigateToProfile,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun ModerationPopulatedList(
    profiles: List<ModerationProfile>,
    isLoadingMore: Boolean,
    loadError: UiError?,
    loadMoreError: UiError?,
    actionText: String,
    onRefresh: () -> Unit,
    onDismissLoadError: () -> Unit,
    onLoadMore: () -> Unit,
    onAction: (ModerationProfile) -> Unit,
    onNavigateToProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(listState, profiles.size, isLoadingMore, loadMoreError) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItem = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItem >= totalItems - 5
        }.collect { shouldLoadMore ->
            if (shouldLoadMore && !isLoadingMore && loadMoreError == null) {
                onLoadMore()
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        if (loadError != null) {
            item(key = "moderation-refresh-error") {
                CatbirdInlineErrorBanner(
                    error = loadError,
                    onRetry = onRefresh,
                    onDismiss = onDismissLoadError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        items(profiles, key = { it.did }) { profile ->
            ModerationProfileRow(
                profile = profile,
                actionText = actionText,
                onActionClick = { onAction(profile) },
                onRowClick = { onNavigateToProfile(profile.did) },
            )
            HorizontalDivider()
        }

        if (isLoadingMore) {
            item(key = "moderation-loading-more") {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        } else if (loadMoreError != null) {
            item(key = "moderation-load-more-error") {
                CatbirdInlineErrorBanner(
                    error = loadMoreError,
                    onRetry = onLoadMore,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun ModerationProfileRow(
    profile: ModerationProfile,
    actionText: String,
    onActionClick: () -> Unit,
    onRowClick: () -> Unit = {},
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onRowClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = profile.avatarUrl,
            displayName = profile.displayName ?: profile.handle,
            size = 40.dp,
        )

        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
        ) {
            profile.displayName?.let { displayName ->
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "@${profile.handle}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        TextButton(onClick = onActionClick) {
            Text(actionText)
        }
    }
}
