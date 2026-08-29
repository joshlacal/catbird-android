package blue.catbird.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.Member
import blue.catbird.ui.components.AvatarImage

enum class MemberFilterTab(val title: String) {
    ALL("All"),
    ADMINS("Admins"),
    MEMBERS("Members"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupMembersScreen(
    onBack: () -> Unit,
    onAddMember: () -> Unit,
    viewModel: GroupDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(MemberFilterTab.ALL) }
    val snackbarHostState = remember { SnackbarHostState() }

    var actionTargetMemberDid by rememberSaveable { mutableStateOf<String?>(null) }
    var showActionSheet by rememberSaveable { mutableStateOf(false) }
    var confirmRemoveTargetDid by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDemoteTargetDid by rememberSaveable { mutableStateOf<String?>(null) }

    val actionTargetMember = remember(actionTargetMemberDid, uiState.members) {
        uiState.members.find { it.did == actionTargetMemberDid }
    }
    val confirmRemoveTarget = remember(confirmRemoveTargetDid, uiState.members) {
        uiState.members.find { it.did == confirmRemoveTargetDid }
    }
    val confirmDemoteTarget = remember(confirmDemoteTargetDid, uiState.members) {
        uiState.members.find { it.did == confirmDemoteTargetDid }
    }

    val filteredMembers = remember(uiState.members, searchQuery, selectedFilter) {
        uiState.members.filter { item ->
            val matchesFilter = when (selectedFilter) {
                MemberFilterTab.ALL -> true
                MemberFilterTab.ADMINS -> item.role == Member.ROLE_ADMIN || item.role == Member.ROLE_OWNER
                MemberFilterTab.MEMBERS -> item.role != Member.ROLE_ADMIN && item.role != Member.ROLE_OWNER
            }
            val matchesQuery = searchQuery.isBlank() ||
                (item.displayName?.contains(searchQuery, ignoreCase = true) == true) ||
                (item.handle?.contains(searchQuery, ignoreCase = true) == true) ||
                item.did.contains(searchQuery, ignoreCase = true)

            matchesFilter && matchesQuery
        }
    }

    val adminCount = remember(uiState.members) {
        uiState.members.count { it.role == Member.ROLE_ADMIN || it.role == Member.ROLE_OWNER }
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
                title = {
                    Column {
                        Text("Members", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${uiState.members.size} total • $adminCount admins",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Navigate back")
                    }
                },
                actions = {
                    if (uiState.isCurrentUserAdmin) {
                        IconButton(
                            onClick = onAddMember,
                            modifier = Modifier.semantics { contentDescription = "Add new member to group" },
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = null)
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search members by name or @handle...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search query")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )

            // Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MemberFilterTab.values().forEach { tab ->
                    FilterChip(
                        selected = selectedFilter == tab,
                        onClick = { selectedFilter = tab },
                        label = {
                            val count = when (tab) {
                                MemberFilterTab.ALL -> uiState.members.size
                                MemberFilterTab.ADMINS -> adminCount
                                MemberFilterTab.MEMBERS -> uiState.members.size - adminCount
                            }
                            Text("${tab.title} ($count)")
                        },
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(top = 8.dp))

            // Member List
            if (filteredMembers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) "No members found matching \"$searchQuery\""
                        else "No members in this category",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(
                        items = filteredMembers,
                        key = { it.did },
                        contentType = { "member_row" },
                    ) { member ->
                        FullMemberListItem(
                            member = member,
                            canManage = uiState.isCurrentUserAdmin && !member.isCurrentUser,
                            onClick = {
                                if (uiState.isCurrentUserAdmin && !member.isCurrentUser) {
                                    actionTargetMemberDid = member.did
                                    showActionSheet = true
                                }
                            },
                            onMoreClick = {
                                actionTargetMemberDid = member.did
                                showActionSheet = true
                            },
                        )
                    }
                }
            }
        }
    }

    // Contextual Action BottomSheet
    if (showActionSheet && actionTargetMember != null) {
        val target = actionTargetMember!!
        val isTargetAdmin = target.role == Member.ROLE_ADMIN || target.role == Member.ROLE_OWNER

        ModalBottomSheet(
            onDismissRequest = {
                showActionSheet = false
                actionTargetMemberDid = null
            },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(bottom = 12.dp),
                ) {
                    AvatarImage(
                        avatarUrl = target.avatarUrl,
                        displayName = target.displayName ?: target.handle ?: target.did,
                        size = 48.dp,
                    )
                    Column {
                        Text(
                            text = target.displayName ?: target.handle ?: target.did,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        target.handle?.let {
                            Text(
                                text = "@$it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                HorizontalDivider()

                if (uiState.isCurrentUserAdmin) {
                    if (isTargetAdmin) {
                        ListItem(
                            headlineContent = { Text("Demote from Admin") },
                            leadingContent = {
                                Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            },
                            modifier = Modifier.clickable {
                                showActionSheet = false
                                confirmDemoteTargetDid = target.did
                            },
                        )
                    } else {
                        ListItem(
                            headlineContent = { Text("Promote to Admin") },
                            leadingContent = {
                                Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            },
                            modifier = Modifier.clickable {
                                showActionSheet = false
                                viewModel.promoteToAdmin(target.did)
                            },
                        )
                    }

                    ListItem(
                        headlineContent = {
                            Text("Remove from Group", color = MaterialTheme.colorScheme.error)
                        },
                        leadingContent = {
                            Icon(Icons.Default.PersonRemove, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        },
                        modifier = Modifier.clickable {
                            showActionSheet = false
                            confirmRemoveTargetDid = target.did
                        },
                    )
                }

                ListItem(
                    headlineContent = {
                        Text("Block User", color = MaterialTheme.colorScheme.error)
                    },
                    leadingContent = {
                        Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    modifier = Modifier.clickable {
                        showActionSheet = false
                        viewModel.blockMember(target.did)
                    },
                )

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Confirmation: Remove Member
    if (confirmRemoveTarget != null) {
        val target = confirmRemoveTarget!!
        AlertDialog(
            onDismissRequest = { confirmRemoveTargetDid = null },
            title = { Text("Remove Member?") },
            text = {
                Text("Are you sure you want to remove ${target.displayName ?: target.handle ?: "this user"} from the group? They will lose access to all future messages.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val did = target.did
                        confirmRemoveTargetDid = null
                        viewModel.removeMember(did)
                    },
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveTargetDid = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    // Confirmation: Demote Admin
    if (confirmDemoteTarget != null) {
        val target = confirmDemoteTarget!!
        AlertDialog(
            onDismissRequest = { confirmDemoteTargetDid = null },
            title = { Text("Demote Admin?") },
            text = {
                Text("${target.displayName ?: target.handle ?: "This user"} will lose all admin controls and group management permissions.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val did = target.did
                        confirmDemoteTargetDid = null
                        viewModel.demoteAdmin(did)
                    },
                ) {
                    Text("Demote", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDemoteTargetDid = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
fun FullMemberListItem(
    member: GroupMemberItem,
    canManage: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val isAdmin = member.role == Member.ROLE_ADMIN || member.role == Member.ROLE_OWNER

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AvatarImage(
            avatarUrl = member.avatarUrl,
            displayName = member.displayName ?: member.handle ?: member.did,
            size = 44.dp,
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = member.displayName ?: member.handle ?: member.did,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (member.isCurrentUser) {
                    Text(
                        text = "(you)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                member.handle?.let { handle ->
                    Text(
                        text = "@$handle",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (isAdmin) {
                    AdminBadge()
                }
            }
        }

        if (!member.isCurrentUser) {
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier
                    .size(40.dp)
                    .semantics { contentDescription = "Actions for ${member.displayName ?: member.handle ?: member.did}" },
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun AdminBadge() {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.semantics { contentDescription = "Admin role badge" },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = "Admin",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}
