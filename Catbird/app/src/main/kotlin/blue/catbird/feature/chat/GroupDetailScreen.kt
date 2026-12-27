package blue.catbird.feature.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.Member
import blue.catbird.ui.components.AvatarImage
import com.yalantis.ucrop.UCrop
import java.io.File
import java.util.UUID

data class SquareCropInput(
    val sourceUri: Uri,
    val destinationUri: Uri,
)

class SquareCropContract : ActivityResultContract<SquareCropInput, Uri?>() {
    override fun createIntent(
        context: Context,
        input: SquareCropInput,
    ): Intent {
        val options =
            UCrop.Options().apply {
                setCompressionFormat(android.graphics.Bitmap.CompressFormat.JPEG)
                setCompressionQuality(90)
                setCircleDimmedLayer(true)
                setShowCropGrid(false)
                setHideBottomControls(false)
            }
        return UCrop
            .of(input.sourceUri, input.destinationUri)
            .withAspectRatio(1f, 1f)
            .withMaxResultSize(1000, 1000)
            .withOptions(options)
            .getIntent(context)
    }

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): Uri? {
        if (resultCode == Activity.RESULT_OK && intent != null) {
            return UCrop.getOutput(intent)
        }
        return null
    }
}

fun createSquareCropDestinationUri(context: Context): Uri {
    val file = File(context.cacheDir, "avatar_crop_${UUID.randomUUID()}.jpg")
    return Uri.fromFile(file)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupDetailScreen(
    onBack: () -> Unit,
    onLeft: () -> Unit,
    onAddMember: () -> Unit,
    onViewHistory: () -> Unit,
    onViewMembers: () -> Unit = {},
    viewModel: GroupDetailViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showLeaveDialog by remember { mutableStateOf(false) }
    var showMuteSheet by remember { mutableStateOf(false) }
    var showEditInfoSheet by remember { mutableStateOf(false) }
    var showInviteLinksSheet by remember { mutableStateOf(false) }
    var reportTargetDid by remember { mutableStateOf<String?>(null) }
    var showReportDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var blockTargetDid by remember { mutableStateOf<String?>(null) }
    val isMuted = isMutedNow(uiState.mutedUntil)

    val cropLauncher =
        rememberLauncherForActivityResult(
            contract = SquareCropContract(),
        ) { croppedUri ->
            if (croppedUri != null) {
                viewModel.updateGroupAvatar(croppedUri)
            }
        }

    val photoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { sourceUri ->
            if (sourceUri != null) {
                val destUri = createSquareCropDestinationUri(context)
                cropLauncher.launch(SquareCropInput(sourceUri, destUri))
            }
        }

    LaunchedEffect(uiState.didLeave) {
        if (uiState.didLeave) onLeft()
    }

    LaunchedEffect(uiState.blockSuccess) {
        if (uiState.blockSuccess) {
            snackbarHostState.showSnackbar("Blocked member successfully")
            viewModel.clearBlockSuccess()
        }
    }

    LaunchedEffect(uiState.reportSuccess) {
        if (uiState.reportSuccess) {
            snackbarHostState.showSnackbar("Report sent to Catbird moderation")
            viewModel.clearReportSuccess()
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
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
            ) {
                // Header with Group Avatar, Title & Description
                item {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // Group Avatar with Edit Badge Overlay
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(96.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(88.dp),
                            ) {
                                AvatarImage(
                                    avatarUrl = uiState.avatarUrl,
                                    displayName = uiState.conversationName,
                                    size = 88.dp,
                                )

                                if (uiState.isUploadingAvatar) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .matchParentSize()
                                                .background(
                                                    MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f),
                                                    shape = CircleShape,
                                                ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    }
                                }
                            }

                            if (!uiState.isUploadingAvatar && uiState.isCurrentUserAdmin) {
                                IconButton(
                                    onClick = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    },
                                    modifier =
                                        Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(48.dp)
                                            .semantics { contentDescription = "Change group photo" },
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(28.dp)
                                                .background(MaterialTheme.colorScheme.primary, shape = CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // Title & Edit Button
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = uiState.conversationName,
                                style = MaterialTheme.typography.headlineMedium,
                            )
                            if (uiState.isCurrentUserAdmin) {
                                IconButton(
                                    onClick = { showEditInfoSheet = true },
                                    modifier = Modifier.semantics { contentDescription = "Edit group info" },
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // Description
                        if (uiState.description.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = uiState.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }

                        Spacer(Modifier.height(6.dp))

                        // Member count & encrypted label
                        Text(
                            text = "${uiState.members.size} members",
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

                uiState.historyBackupEnabled?.let { enabled ->
                    item {
                        Text(
                            text = if (enabled) "Encrypted history backup is allowed" else "Encrypted history backup is off",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                // Notifications row
                item {
                    Row(
                        modifier =
                            Modifier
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
                                if (isMuted) {
                                    viewModel.setMuted(null)
                                } else {
                                    showMuteSheet = true
                                }
                            },
                        ) {
                            Text(if (isMuted) "Unmute" else "Mute")
                        }
                    }
                }

                item { HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp)) }

                // Add member & Invite Links (admin only)
                if (uiState.isCurrentUserAdmin) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onAddMember,
                                modifier = Modifier.fillMaxWidth(),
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
                            OutlinedButton(
                                onClick = {
                                    viewModel.refreshInviteLinks()
                                    showInviteLinksSheet = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(
                                    Icons.Default.Link,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    "  Invite Links",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }

                // Members section header with "View all" and "View history"
                item {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Members",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            TextButton(onClick = onViewMembers) {
                                Text("View all (${uiState.members.size})")
                            }
                        }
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
                        onReport = {
                            reportTargetDid = member.did
                            showReportDialog = true
                        },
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

                // Report & Leave group
                item {
                    OutlinedButton(
                        onClick = {
                            reportTargetDid = null
                            showReportDialog = true
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(
                            Icons.Default.Flag,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            "  Report Group",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                // Leave group
                item {
                    OutlinedButton(
                        onClick = { showLeaveDialog = true },
                        modifier =
                            Modifier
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

    if (showEditInfoSheet) {
        EditGroupInfoSheet(
            currentTitle = uiState.conversationName,
            currentDescription = uiState.description,
            isSaving = uiState.isSavingMetadata,
            onDismiss = { showEditInfoSheet = false },
            onSave = { newTitle, newDesc ->
                viewModel.updateGroupInfo(newTitle, newDesc)
                showEditInfoSheet = false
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

    if (showInviteLinksSheet) {
        ManageGroupInviteLinksSheet(
            links = uiState.inviteLinks,
            busy = uiState.isManagingInviteLinks,
            onDismiss = { showInviteLinksSheet = false },
            onCreateLink = viewModel::createGroupInviteLink,
            onRevokeLink = viewModel::revokeGroupInviteLink,
        )
    }

    if (showReportDialog) {
        EncryptedChatReportDialog(
            title = if (reportTargetDid != null) "Report Member" else "Report Encrypted Group",
            onDismiss = {
                showReportDialog = false
                reportTargetDid = null
            },
            onSubmit = { reasonType ->
                val target = reportTargetDid
                showReportDialog = false
                reportTargetDid = null
                viewModel.reportGroupOrMember(target, reasonType)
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
    onReport: () -> Unit = {},
) {
    var showMenu by remember { mutableStateOf(false) }
    val isAdmin = member.role == Member.ROLE_ADMIN || member.role == Member.ROLE_OWNER

    Row(
        modifier =
            Modifier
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
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                modifier = Modifier.size(10.dp),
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
                        text = { Text("Report") },
                        leadingIcon = {
                            Icon(Icons.Default.Flag, contentDescription = null)
                        },
                        onClick = {
                            showMenu = false
                            onReport()
                        },
                    )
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
