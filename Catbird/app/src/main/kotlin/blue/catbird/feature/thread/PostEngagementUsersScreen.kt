package blue.catbird.feature.thread

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.AvatarImage
import kotlinx.coroutines.flow.StateFlow

@Composable
fun PostLikedByScreen(
    onBack: () -> Unit,
    onUserClick: (String) -> Unit = {},
    viewModel: PostEngagementViewModel = hiltViewModel(),
) {
    PostEngagementUsersScreen(
        kind = EngagementKind.LIKES,
        title = "Liked by",
        defaultErrorMessage = "Failed to load likes",
        emptyMessage = "No likes yet",
        stateFlow = viewModel.likedBy,
        didOf = { it.did },
        handleOf = { it.handle },
        displayNameOf = { it.displayName },
        avatarUrlOf = { it.avatarUrl },
        onBack = onBack,
        onUserClick = onUserClick,
        viewModel = viewModel,
    )
}

@Composable
fun PostRepostedByScreen(
    onBack: () -> Unit,
    onUserClick: (String) -> Unit = {},
    viewModel: PostEngagementViewModel = hiltViewModel(),
) {
    PostEngagementUsersScreen(
        kind = EngagementKind.REPOSTS,
        title = "Reposted by",
        defaultErrorMessage = "Failed to load reposts",
        emptyMessage = "No reposts yet",
        stateFlow = viewModel.repostedBy,
        didOf = { it.did },
        handleOf = { it.handle },
        displayNameOf = { it.displayName },
        avatarUrlOf = { it.avatarUrl },
        onBack = onBack,
        onUserClick = onUserClick,
        viewModel = viewModel,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> PostEngagementUsersScreen(
    kind: EngagementKind,
    title: String,
    defaultErrorMessage: String,
    emptyMessage: String,
    stateFlow: StateFlow<EngagementUiState<T>>,
    didOf: (T) -> String,
    handleOf: (T) -> String,
    displayNameOf: (T) -> String?,
    avatarUrlOf: (T) -> String?,
    onBack: () -> Unit,
    onUserClick: (String) -> Unit,
    viewModel: PostEngagementViewModel,
) {
    val uiState by stateFlow.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(kind) {
        viewModel.loadInitial(kind)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 5
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && !uiState.isLoadingMore && uiState.cursor != null) {
            viewModel.loadMore(kind)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                uiState.isLoading && uiState.items.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.error != null && uiState.items.isEmpty() -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = uiState.error ?: defaultErrorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        FilledTonalButton(
                            onClick = { viewModel.refresh(kind) },
                            shape = CircleShape,
                            modifier = Modifier.padding(top = 12.dp),
                        ) {
                            Text("Retry")
                        }
                    }
                }
                uiState.items.isEmpty() -> {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                    ) {
                        Text(
                            text = emptyMessage,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(uiState.items, key = { didOf(it) }) { user ->
                            val did = didOf(user)
                            val handle = handleOf(user)
                            val label = displayNameOf(user)?.takeIf { it.isNotBlank() } ?: handle
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onUserClick(did) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AvatarImage(
                                    avatarUrl = avatarUrlOf(user),
                                    contentDescription = label,
                                    displayName = label,
                                    size = 48.dp,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape),
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "@$handle",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                        }

                        if (uiState.isLoadingMore) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
