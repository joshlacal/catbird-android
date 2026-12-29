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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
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
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.ui.components.AvatarImage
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
    onLoadMore: () -> Unit,
    onAction: (ModerationProfile) -> Unit,
    onBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    showBackButton: Boolean,
    viewModel: ModerationSettingsViewModel,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val profiles =
        when (tab) {
            ModerationTab.MUTED -> uiState.mutedAccounts
            ModerationTab.BLOCKED -> uiState.blockedAccounts
        }

    LaunchedEffect(tab) {
        viewModel.onTabSelected(tab)
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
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

            ModerationAccountList(
                profiles = profiles,
                isLoading = uiState.isLoading,
                isLoadingMore = uiState.isLoadingMore,
                emptyText = emptyText,
                actionText = actionText,
                onLoadMore = onLoadMore,
                onAction = onAction,
                onNavigateToProfile = onNavigateToProfile,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModerationSettingsScreen(
    onBack: () -> Unit,
    viewModel: ModerationSettingsViewModel = hiltViewModel(),
    onNavigateToProfile: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            snackbarHostState.showSnackbar(error)
            viewModel.dismissError()
        }
    }

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            CatbirdTopAppBar(
                title = stringResource(R.string.settings_detail_muted_blocked),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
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
            PrimaryTabRow(selectedTabIndex = uiState.selectedTab.ordinal) {
                Tab(
                    selected = uiState.selectedTab == ModerationTab.MUTED,
                    onClick = { viewModel.onTabSelected(ModerationTab.MUTED) },
                    text = { Text(stringResource(R.string.settings_detail_muted)) },
                )
                Tab(
                    selected = uiState.selectedTab == ModerationTab.BLOCKED,
                    onClick = { viewModel.onTabSelected(ModerationTab.BLOCKED) },
                    text = { Text(stringResource(R.string.settings_detail_blocked)) },
                )
            }

            when (uiState.selectedTab) {
                ModerationTab.MUTED -> {
                    ModerationAccountList(
                        profiles = uiState.mutedAccounts,
                        isLoading = uiState.isLoading,
                        isLoadingMore = uiState.isLoadingMore,
                        emptyText = stringResource(R.string.settings_detail_no_muted_accounts),
                        actionText = "Unmute",
                        onLoadMore = viewModel::loadMoreMuted,
                        onAction = viewModel::unmute,
                        onNavigateToProfile = onNavigateToProfile,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                ModerationTab.BLOCKED -> {
                    ModerationAccountList(
                        profiles = uiState.blockedAccounts,
                        isLoading = uiState.isLoading,
                        isLoadingMore = uiState.isLoadingMore,
                        emptyText = stringResource(R.string.settings_detail_no_blocked_accounts),
                        actionText = "Unblock",
                        onLoadMore = viewModel::loadMoreBlocked,
                        onAction = viewModel::unblock,
                        onNavigateToProfile = onNavigateToProfile,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModerationAccountList(
    profiles: List<ModerationProfile>,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    emptyText: String,
    actionText: String,
    onLoadMore: () -> Unit,
    onAction: (ModerationProfile) -> Unit,
    onNavigateToProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isLoading && profiles.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (profiles.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val listState = rememberLazyListState()

    LaunchedEffect(listState, profiles.size) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItem = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItem >= totalItems - 5
        }.collect { shouldLoadMore ->
            if (shouldLoadMore && !isLoadingMore) {
                onLoadMore()
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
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
            item {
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
