package blue.catbird.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.ui.components.AvatarImage
import blue.catbird.theme.accentTextColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(
    onBack: () -> Unit,
    onLeft: () -> Unit,
    onAddMember: () -> Unit,
    onViewHistory: () -> Unit,
    viewModel: GroupDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showMuteSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var blockTargetDid by remember { mutableStateOf<String?>(null) }
    val isMuted = isMutedNow(uiState.mutedUntil)

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) onLeft()
    }

    LaunchedEffect(uiState.blockSuccess) {
        if (uiState.blockSuccess) {
            snackbarHostState.showSnackbar("Blocked member successfully")
            viewModel.clearBlockSuccess()
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            snackbarHostState.showSnackbar(error)
            viewModel.clearError()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Group Info", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        if (uiState.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                // Conversation name header
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                uiState.conversationName,
                                style = MaterialTheme.typography.headlineMedium,
                            )
                            if (uiState.isCurrentUserAdmin) {
                                IconButton(
                                    onClick = { showRenameDialog = true },
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Rename group",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${uiState.members.size} members",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                            Text(
                                "End-to-end encrypted",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        }
                    }
                }

                item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp)) }

                // Notifications row
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            if (isMuted) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Notifications",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                if (isMuted) "Muted" else "On",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = {
                                if (isMuted) viewModel.setMuted(null)
                                else showMuteSheet = true
                            },
                        ) {
                            Text(if (isMuted) "Unmute" else "Mute")
                        }
                    }
                }

                item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp)) }

                // Add member (admin only)
                if (uiState.isCurrentUserAdmin) {
                    item {
                        FilledTonalButton(
                            onClick = onAddMember,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(
                                Icons.Default.PersonAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                "  Add Member",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }

                // Members section header + history entry
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Members",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        TextButton(onClick = onViewHistory) {
                            Text("View history")
                        }
                    }
                }

                items(
                    uiState.members,
                    key = { it.did },
                    contentType = { "member" },
                ) { member ->
                    MemberRow(
                        member = member,
                        canManage = uiState.isCurrentUserAdmin && !member.isCurrentUser,
                        onRemove = { viewModel.removeMember(member.did) },
                        onPromote = { viewModel.promoteAdmin(member.did) },
                        onDemote = { viewModel.demoteAdmin(member.did) },
                        onBlock = { blockTargetDid = member.did },
                    )
                }

                // Error
                uiState.error?.let { error ->
                    item {
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }

                item {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                // Leave group
                item {
                    OutlinedButton(
                        onClick = { showLeaveDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            "Leave Group",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    if (showMuteSheet) {
        MuteDurationSheet(
            isCurrentlyMuted = isMuted,
            onDismiss = { showMuteSheet = false },
            onSelect = { mutedUntil ->
                viewModel.setMuted(mutedUntil)
                showMuteSheet = false
            },
        )
    }

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            title = { Text("Leave Group?") },
            text = {
                Text("You'll no longer receive messages from this conversation.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLeaveDialog = false
                        viewModel.leaveGroup()
                    },
                ) {
                    Text("Leave", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showRenameDialog) {
        var draft by remember { mutableStateOf(uiState.conversationName) }
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isRenaming) showRenameDialog = false
            },
            title = { Text("Rename group") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    enabled = !uiState.isRenaming,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !uiState.isRenaming &&
                        draft.trim().isNotEmpty() &&
                        draft.trim() != uiState.conversationName,
                    onClick = {
                        viewModel.renameGroup(draft)
                        showRenameDialog = false
                    },
                ) {
                    if (uiState.isRenaming) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Save")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !uiState.isRenaming,
                    onClick = { showRenameDialog = false },
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    if (blockTargetDid != null) {
        AlertDialog(
            onDismissRequest = { blockTargetDid = null },
            title = { Text("Block member?") },
            text = {
                Text("They will not be able to message you, and you will leave all shared conversations.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val did = blockTargetDid!!
                        blockTargetDid = null
                        viewModel.blockMember(did)
                    },
                ) {
                    Text("Block", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { blockTargetDid = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun MemberRow(
    member: GroupMemberItem,
    canManage: Boolean,
    onRemove: () -> Unit,
    onPromote: () -> Unit,
    onDemote: () -> Unit,
    onBlock: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val isAdmin = member.role == MemberEntity.ROLE_ADMIN

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarImage(
            avatarUrl = member.avatarUrl,
            displayName = member.displayName ?: member.handle ?: member.did,
            size = 40.dp,
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = member.displayName ?: member.handle ?: member.did,
                    style = MaterialTheme.typography.titleSmall,
                )
                if (member.isCurrentUser) {
                    Text(
                        "(you)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                member.handle?.let { handle ->
                    Text(
                        "@$handle",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isAdmin) {
                    Text(
                        "Admin",
                        style = MaterialTheme.typography.labelSmall,
                        color = accentTextColor(),
                    )
                }
            }
        }

        if (!member.isCurrentUser) {
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "Member actions",
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    if (canManage) {
                        if (isAdmin) {
                            DropdownMenuItem(
                                text = { Text("Demote from admin") },
                                leadingIcon = {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onDemote()
                                },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Promote to admin") },
                                leadingIcon = {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onPromote()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Remove from group",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.PersonRemove,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                showMenu = false
                                onRemove()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Block",
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Block,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            showMenu = false
                            onBlock()
                        },
                    )
                }
            }
        }
    }
}
