package blue.catbird.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.EmptyStateView
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.icons.CatbirdIcons
import blue.catbird.ui.theme.CatbirdTheme
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRequestsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (String) -> Unit = {},
    viewModel: ChatRequestsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val spacing = CatbirdTheme.spacing

    CatbirdScreenScaffold(
        title = "Chat Requests",
        onNavigateBack = onNavigateBack,
        centerAlignedTopBar = false,
    ) {
        when {
            uiState.isLoading -> {
                LoadingView(message = "Loading chat requests…")
            }

            uiState.error != null && uiState.requests.isEmpty() -> {
                ErrorStateView(
                    message = uiState.error!!,
                    onRetry = viewModel::refresh,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            uiState.requests.isEmpty() -> {
                EmptyStateView(
                    title = "No chat requests",
                    subtitle = "Pending chat requests from the server will appear here.",
                    icon = CatbirdIcons.messageSquare,
                )
            }

            else -> {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = viewModel::refresh,
                    state = rememberPullToRefreshState(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    androidx.compose.foundation.lazy.LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(spacing.large),
                        contentPadding = PaddingValues(
                            start = spacing.screenHorizontal,
                            end = spacing.screenHorizontal,
                            bottom = spacing.xxxLarge,
                        ),
                    ) {
                        item {
                            RequestsSummaryCard(
                                pendingCount = uiState.requests.size,
                                actionsSupported = uiState.actionsSupported,
                                message = uiState.actionUnavailableMessage,
                            )
                        }

                        uiState.error?.let { error ->
                            item {
                                NoticeCard(
                                    message = error,
                                    isError = true,
                                )
                            }
                        }

                        items(
                            items = uiState.requests,
                            key = { it.requestId },
                        ) { request ->
                            ChatRequestCard(
                                request = request,
                                onAccept = { viewModel.acceptRequest(request.requestId) },
                                onDecline = { viewModel.declineRequest(request.requestId) },
                                actionsEnabled = uiState.actionsSupported,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestsSummaryCard(
    pendingCount: Int,
    actionsSupported: Boolean,
    message: String,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
            Text(
                text = if (pendingCount == 1) "1 request waiting" else "$pendingCount requests waiting",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = if (actionsSupported) {
                    "Review who is trying to reach you before messages are delivered."
                } else {
                    message
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
            )
        }
    }
}

@Composable
private fun NoticeCard(
    message: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
            modifier = Modifier.padding(
                horizontal = CatbirdTheme.spacing.large,
                vertical = CatbirdTheme.spacing.medium,
            ),
        )
    }
}

@Composable
private fun ChatRequestCard(
    request: ChatRequestUiModel,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    actionsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val dateFormat = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    val requestIcon = if (request.groupId != null) Icons.Default.Group else CatbirdIcons.messageSquare

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = requestIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(spacing.medium),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.medium))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = request.requestTypeLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = request.senderDid,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            request.groupId?.let { groupId ->
                Text(
                    text = "Group ID: $groupId",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = heldMessageCountLabel(request.heldMessageCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = dateFormat.format(request.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = "Expires ${dateFormat.format(request.expiresAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.medium),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CatbirdButton(
                    text = "Decline",
                    onClick = onDecline,
                    enabled = actionsEnabled,
                    modifier = Modifier.weight(1f),
                    style = CatbirdButtonStyle.Secondary,
                )
                CatbirdButton(
                    text = "Accept",
                    onClick = onAccept,
                    enabled = actionsEnabled,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun heldMessageCountLabel(messageCount: Long): String {
    return when (messageCount) {
        0L -> "No held messages"
        1L -> "1 held message"
        else -> "$messageCount held messages"
    }
}
