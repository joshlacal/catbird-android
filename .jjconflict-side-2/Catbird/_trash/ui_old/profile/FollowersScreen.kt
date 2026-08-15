package blue.catbird.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.domain.model.ProfileView
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.components.PullToRefreshContainer
import blue.catbird.ui.components.UserRow
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun FollowersScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    viewModel: FollowersViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    val spacing = CatbirdTheme.spacing

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItems = listState.layoutInfo.totalItemsCount
            lastVisible >= totalItems - 5 && uiState.hasMore && !uiState.isLoadingMore
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadFollowers(reset = false)
    }

    CatbirdScreenScaffold(
        title = "Followers",
        onNavigateBack = onNavigateBack,
        centerAlignedTopBar = false,
        contentMaxWidth = 960.dp,
    ) {
        when {
            uiState.isLoading && uiState.users.isEmpty() -> {
                LoadingView(message = "Loading followers…")
            }
            uiState.error != null && uiState.users.isEmpty() -> {
                ErrorStateView(
                    message = uiState.error!!,
                    onRetry = { viewModel.loadFollowers(reset = true) },
                )
            }
            uiState.users.isEmpty() -> {
                EmptyStateView(
                    title = "No followers yet",
                    subtitle = "People who follow this profile will appear here.",
                )
            }
            else -> {
                PullToRefreshContainer(
                    isRefreshing = uiState.isLoading && uiState.users.isNotEmpty(),
                    onRefresh = { viewModel.loadFollowers(reset = true) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(spacing.small),
                        contentPadding = PaddingValues(
                            start = spacing.screenHorizontal,
                            end = spacing.screenHorizontal,
                            top = spacing.medium,
                            bottom = spacing.xxxLarge,
                        ),
                    ) {
                        items(items = uiState.users, key = { it.did }) { user ->
                            FollowUserRow(
                                user = user,
                                myDid = uiState.myDid,
                                onClick = { onNavigateToProfile(user.did) },
                                onFollowToggle = { viewModel.toggleFollow(user) },
                            )
                        }
                        if (uiState.isLoadingMore) {
                            item(key = "loading_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(spacing.large),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.padding(spacing.small))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FollowUserRow(
    user: ProfileView,
    myDid: String?,
    onClick: () -> Unit,
    onFollowToggle: () -> Unit,
) {
    val isMe = user.did == myDid
    val spacing = CatbirdTheme.spacing

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        UserRow(
            displayName = user.displayName ?: user.handle,
            handle = if (user.handle.startsWith("@")) user.handle else "@${user.handle}",
            avatarUrl = user.avatarUrl,
            onClick = onClick,
            trailing = if (!isMe) {
                {
                    CatbirdButton(
                        text = if (user.isFollowing) "Following" else "Follow",
                        onClick = onFollowToggle,
                        style = if (user.isFollowing) {
                            CatbirdButtonStyle.Secondary
                        } else {
                            CatbirdButtonStyle.Tonal
                        },
                    )
                }
            } else {
                null
            },
            modifier = Modifier.padding(horizontal = spacing.small, vertical = spacing.xSmall),
        )
    }
}
