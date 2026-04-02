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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.conversation.components.MemberActionsSheet
import blue.catbird.ui.conversation.components.MemberListItem
import blue.catbird.ui.theme.CatbirdTheme
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(
    conversationId: String,
    onNavigateBack: () -> Unit,
    viewModel: AdminDashboardViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    var selectedMember by remember { mutableStateOf<GroupMemberUiModel?>(null) }
    val spacing = CatbirdTheme.spacing

    CatbirdScreenScaffold(
        title = "Admin Dashboard",
        onNavigateBack = onNavigateBack,
        centerAlignedTopBar = false,
    ) {
        when {
            uiState.isLoading && uiState.members.isEmpty() -> {
                LoadingView(message = "Loading admin tools…")
            }
            uiState.error != null && uiState.members.isEmpty() -> {
                ErrorStateView(message = uiState.error ?: "Unknown error")
            }
            else -> {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = { viewModel.refresh() },
                    state = rememberPullToRefreshState(),
                ) {
                    androidx.compose.foundation.lazy.LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(spacing.large),
                        contentPadding = PaddingValues(
                            start = spacing.screenHorizontal,
                            end = spacing.screenHorizontal,
                            top = spacing.medium,
                            bottom = spacing.xxxLarge,
                        ),
                    ) {
                        item {
                            AdminSummaryCard(uiState = uiState)
                        }
                        item {
                            StatsSection(uiState = uiState)
                        }
                        item {
                            SectionHeader(text = "Members (${uiState.memberCount})")
                        }
                        items(
                            items = uiState.members,
                            key = { it.did },
                        ) { member ->
                            MemberListItem(
                                member = member,
                                onClick = {
                                    if (!member.isCurrentUser) {
                                        selectedMember = member
                                    }
                                },
                            )
                        }
                        item {
                            ReportsCard()
                        }
                    }
                }
            }
        }
    }

    selectedMember?.let { member ->
        MemberActionsSheet(
            member = member,
            isCurrentUserAdmin = uiState.isCurrentUserAdmin,
            onDismiss = { selectedMember = null },
            onViewProfile = { },
            onPromote = { viewModel.promoteMember(member.did) },
            onDemote = { viewModel.demoteMember(member.did) },
            onRemove = { viewModel.removeMember(member.did) },
        )
    }
}

@Composable
private fun AdminSummaryCard(
    uiState: AdminDashboardUiState,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
            Text(
                text = uiState.conversationTitle.ifEmpty { "Group chat" },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
            uiState.description?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                )
            }
            Text(
                text = "Review membership, epoch state, and pending moderation follow-ups for this conversation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun StatsSection(
    uiState: AdminDashboardUiState,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
        StatCard(
            icon = Icons.Default.Group,
            label = "Members",
            value = uiState.memberCount.toString(),
            modifier = Modifier.weight(1f),
        )
        StatCard(
            icon = Icons.Default.Shield,
            label = "Epoch",
            value = uiState.epoch.toString(),
            modifier = Modifier.weight(1f),
        )
        StatCard(
            icon = Icons.Default.History,
            label = "Created",
            value = uiState.createdAt?.let {
                SimpleDateFormat("MMM d", Locale.getDefault()).format(it)
            } ?: "—",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatCard(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = spacing.medium, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReportsCard(modifier: Modifier = Modifier) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Report,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(spacing.small))
                Text(
                    text = "Reports",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                text = "No reports for this conversation right now.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth(),
    )
}
