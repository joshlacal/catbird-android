package blue.catbird.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.ErrorStateView
import blue.catbird.ui.components.LoadingView
import blue.catbird.ui.conversation.components.EditGroupInfoSheet
import blue.catbird.ui.conversation.components.MemberActionsSheet
import blue.catbird.ui.conversation.components.MemberListItem
import blue.catbird.ui.conversation.components.MuteOptionsSheet
import blue.catbird.ui.theme.CatbirdTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(
    conversationId: String,
    onNavigateBack: () -> Unit,
    onNavigateToAddMember: (String) -> Unit = {},
    onLeaveConversation: () -> Unit = {},
    onNavigateToAdminDashboard: (String) -> Unit = {},
    viewModel: GroupDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    var showLeaveConfirmation by remember { mutableStateOf(false) }
    var showEditSheet by remember { mutableStateOf(false) }
    var showMuteSheet by remember { mutableStateOf(false) }
    var selectedMember by remember { mutableStateOf<GroupMemberUiModel?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val editSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val spacing = CatbirdTheme.spacing

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is GroupDetailEvent.LeaveSuccess -> onLeaveConversation()
                is GroupDetailEvent.LeaveError -> snackbarHostState.showSnackbar(event.message)
                is GroupDetailEvent.MetadataUpdated -> {
                    showEditSheet = false
                    snackbarHostState.showSnackbar("Group info updated")
                }
                is GroupDetailEvent.MetadataUpdateError -> snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    CatbirdScreenScaffold(
        title = "Group info",
        onNavigateBack = onNavigateBack,
        centerAlignedTopBar = false,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        actions = {
            if (uiState.isCurrentUserAdmin) {
                IconButton(onClick = { onNavigateToAdminDashboard(conversationId) }) {
                    Icon(Icons.Default.AdminPanelSettings, contentDescription = "Admin dashboard")
                }
                IconButton(onClick = { showEditSheet = true }) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit group info")
                }
            }
        },
    ) {
        when {
            uiState.isLoading && uiState.members.isEmpty() -> {
                LoadingView(message = "Loading group info…")
            }
            uiState.error != null && uiState.members.isEmpty() -> {
                ErrorStateView(message = uiState.error ?: "Unknown error")
            }
            else -> {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = { viewModel.refreshMembers() },
                    state = rememberPullToRefreshState(),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    androidx.compose.foundation.lazy.LazyColumn(
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.large),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = spacing.screenHorizontal,
                            end = spacing.screenHorizontal,
                            top = spacing.medium,
                            bottom = spacing.xxxLarge,
                        ),
                    ) {
                        item {
                            GroupHeaderCard(uiState = uiState)
                        }
                        item {
                            EncryptionCard()
                        }
                        if (uiState.isCurrentUserAdmin) {
                            item {
                                GroupAdminActionsCard(
                                    onAddMembers = { onNavigateToAddMember(conversationId) },
                                    onOpenAdminDashboard = { onNavigateToAdminDashboard(conversationId) },
                                )
                            }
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
                            NotificationCard(
                                isMuted = uiState.isMuted,
                                onManageNotifications = { showMuteSheet = true },
                            )
                        }
                        item {
                            DangerZoneCard(
                                isLeaving = uiState.isLeaving,
                                onLeaveConversation = { showLeaveConfirmation = true },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLeaveConfirmation) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirmation = false },
            title = { Text("Leave Conversation") },
            text = {
                Text("You will no longer receive messages from this conversation. This cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLeaveConfirmation = false
                        viewModel.leaveConversation()
                    },
                ) {
                    Text("Leave", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirmation = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showEditSheet) {
        EditGroupInfoSheet(
            currentTitle = uiState.conversationTitle,
            currentDescription = uiState.description,
            isSaving = uiState.isSavingMetadata,
            sheetState = editSheetState,
            onDismiss = { showEditSheet = false },
            onSave = { title, description ->
                viewModel.updateGroupInfo(title, description)
            },
        )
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

    if (showMuteSheet) {
        MuteOptionsSheet(
            isMuted = uiState.isMuted,
            onSelectDuration = { duration ->
                viewModel.setMutedUntil(duration.millis)
            },
            onDismiss = { showMuteSheet = false },
        )
    }
}

@Composable
private fun GroupHeaderCard(
    uiState: GroupDetailUiState,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.xLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.small),
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
            ) {
                Text(
                    text = uiState.conversationTitle.take(2).uppercase().ifEmpty { "GC" },
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = spacing.xxLarge, vertical = spacing.large),
                )
            }
            Text(
                text = uiState.conversationTitle.ifEmpty { "Group chat" },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            uiState.description?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                    textAlign = TextAlign.Center,
                )
            }
            Text(
                text = if (uiState.memberCount == 1) "1 member" else "${uiState.memberCount} members",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun EncryptionCard(modifier: Modifier = Modifier) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(spacing.medium),
                )
            }
            Spacer(modifier = Modifier.width(spacing.medium))
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.xSmall)) {
                Text(
                    text = "End-to-end encrypted",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "MLS keeps message history and membership changes protected across devices.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GroupAdminActionsCard(
    onAddMembers: () -> Unit,
    onOpenAdminDashboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.medium),
        ) {
            Text(
                text = "Group management",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.medium)) {
                CatbirdButton(
                    text = "Add members",
                    onClick = onAddMembers,
                    modifier = Modifier.weight(1f),
                    style = CatbirdButtonStyle.Tonal,
                    leadingIcon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                )
                CatbirdButton(
                    text = "Admin tools",
                    onClick = onOpenAdminDashboard,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun NotificationCard(
    isMuted: Boolean,
    onManageNotifications: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = CatbirdTheme.elevation.level1,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.medium),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isMuted) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(spacing.small))
                Text(
                    text = if (isMuted) "Notifications muted" else "Notifications active",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text = if (isMuted) {
                    "Adjust when alerts resume or unmute this group now."
                } else {
                    "Silence this conversation temporarily if you need a break."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CatbirdButton(
                text = if (isMuted) "Manage mute" else "Mute notifications",
                onClick = onManageNotifications,
                style = CatbirdButtonStyle.Secondary,
            )
        }
    }
}

@Composable
private fun DangerZoneCard(
    isLeaving: Boolean,
    onLeaveConversation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.large, vertical = spacing.large),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(spacing.medium),
        ) {
            Text(
                text = "Leave conversation",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "You will stop receiving messages from this group and the action cannot be undone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onLeaveConversation,
                enabled = !isLeaving,
            ) {
                if (isLeaving) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.width(spacing.small))
                }
                Text("Leave group", color = MaterialTheme.colorScheme.error)
            }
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
