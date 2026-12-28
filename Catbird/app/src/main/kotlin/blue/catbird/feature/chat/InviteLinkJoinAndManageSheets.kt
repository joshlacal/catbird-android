package blue.catbird.feature.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.InviteLinkInfo
import blue.catbird.mls.InviteLinkModeDto
import blue.catbird.mls.InviteLinkPreviewInfo
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.RedeemInviteLinkOutcomeDto
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class InviteJoinUiState(
    val preview: InviteLinkPreviewInfo? = null,
    val loading: Boolean = true,
    val joining: Boolean = false,
    val statusNote: String? = null,
    val errorNote: String? = null,
)

internal enum class EncryptedChatReportCategory(
    val label: String,
    val reasonType: String,
) {
    Abuse("Harassment / Abuse", "com.atproto.moderation.defs#reasonRude"),
    Spam("Spam", "com.atproto.moderation.defs#reasonSpam"),
    Other("Other Violation", "com.atproto.moderation.defs#reasonOther"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManageGroupInviteLinksSheet(
    links: List<InviteLinkInfo>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreateLink: (Boolean) -> Unit,
    onRevokeLink: (String) -> Unit,
) {
    val context = LocalContext.current
    var approvalRequired by remember { mutableStateOf(false) }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = CatbirdCornerShapes.xl,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(stringResource(R.string.chat_encrypted_invite_links), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.chat_links_carry_the_group_preview_secret),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = { approvalRequired = false },
                        shape = CatbirdCornerShapes.pill,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(if (!approvalRequired) stringResource(R.string.chat_open_join) else stringResource(R.string.chat_open_join_2))
                    }
                    OutlinedButton(
                        onClick = { approvalRequired = true },
                        shape = CatbirdCornerShapes.pill,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(
                            if (approvalRequired) {
                                stringResource(
                                    R.string.chat_admin_approval,
                                )
                            } else {
                                stringResource(R.string.chat_admin_approval_2)
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onCreateLink(approvalRequired) },
                    enabled = !busy,
                    shape = CatbirdCornerShapes.pill,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Link, contentDescription = null)
                    Text(if (busy) stringResource(R.string.chat_creating) else stringResource(R.string.chat_create_invite_link))
                }
            }
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(stringResource(R.string.chat_active_links, links.size), style = MaterialTheme.typography.titleSmall)
            }
            items(links, key = { it.inviteLinkId }) { link ->
                InviteLinkRowCard(
                    link = link,
                    busy = busy,
                    onCopy = { url -> copyToClipboard(context, url) },
                    onShare = { url -> shareTextLink(context, url) },
                    onRevoke = { onRevokeLink(link.inviteLinkId) },
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun InviteLinkRowCard(
    link: InviteLinkInfo,
    busy: Boolean,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onRevoke: () -> Unit,
) {
    val url = link.inviteUrl
    Card(
        shape = CatbirdCornerShapes.lg,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val modeText = if (link.mode == InviteLinkModeDto.APPROVAL_REQUIRED) "Approval required" else "Open link"
            Text(stringResource(R.string.chat_use_s, modeText, link.useCount), style = MaterialTheme.typography.titleSmall)
            Text(
                text = url ?: stringResource(R.string.chat_link_id_created_on_another_device, link.inviteLinkId.take(8)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!url.isNullOrBlank()) {
                    IconButton(
                        onClick = { onCopy(url) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy invite link")
                    }
                    IconButton(
                        onClick = { onShare(url) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = "Share invite link")
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onRevoke,
                    enabled = !busy,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Revoke invite link", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EncryptedChatReportDialog(
    title: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var selected by remember { mutableStateOf(EncryptedChatReportCategory.Abuse) }
    val semantic = LocalCatbirdSemanticColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = semantic.encryptionShield, modifier = Modifier.size(18.dp))
                    Text(
                        text =
                            stringResource(R.string.chat_catbird_receives_only_the_conversation_account),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EncryptedChatReportCategory.entries.forEach { category ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = selected == category,
                                        role = Role.RadioButton,
                                        onClick = { selected = category },
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected == category, onClick = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(category.label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.common_cancel))
                }
                TextButton(onClick = { onSubmit(selected.reasonType) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.chat_submit_report))
                }
            }
        },
    )
}

@Composable
internal fun InviteLinkJoinDialog(
    rawInviteUrl: String,
    mlsSdkManager: MlsSdkManager,
    onDismiss: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onOpenEncryptedSetup: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var uiState by remember(rawInviteUrl) { mutableStateOf(InviteJoinUiState()) }

    LaunchedEffect(rawInviteUrl) {
        uiState = InviteJoinUiState(loading = true)
        runCatching {
            withContext(Dispatchers.IO) { mlsSdkManager.previewInviteLink(rawInviteUrl) }
        }.onSuccess { info ->
            uiState = uiState.copy(preview = info, loading = false)
        }.onFailure { err ->
            uiState =
                uiState.copy(
                    loading = false,
                    errorNote = err.message ?: "Could not preview this encrypted group invite link.",
                )
        }
    }

    AlertDialog(
        onDismissRequest = { if (!uiState.joining) onDismiss() },
        title = { Text(uiState.preview?.title ?: stringResource(R.string.chat_encrypted_group_invite)) },
        text = { InviteLinkJoinDialogBody(uiState) },
        confirmButton = {
            InviteLinkJoinConfirmButton(
                uiState = uiState,
                clientOpen = mlsSdkManager.clientOrNull() != null,
                onJoin = {
                    uiState = uiState.copy(joining = true, errorNote = null)
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { mlsSdkManager.joinViaInviteLink(rawInviteUrl) }
                        }.onSuccess { result ->
                            if (result.outcome == RedeemInviteLinkOutcomeDto.JOIN_REQUESTED) {
                                uiState = uiState.copy(joining = false, statusNote = "Join request sent to group admins.")
                            } else {
                                uiState = uiState.copy(joining = false)
                                onDismiss()
                                onOpenConversation(result.conversationId)
                            }
                        }.onFailure { err ->
                            uiState = uiState.copy(joining = false, errorNote = err.message ?: "Could not join group.")
                        }
                    }
                },
                onSetup = {
                    onDismiss()
                    onOpenEncryptedSetup()
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !uiState.joining, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
private fun InviteLinkJoinDialogBody(uiState: InviteJoinUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (uiState.loading) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
        }
        uiState.preview?.let { info ->
            if (!info.active) {
                Text(
                    stringResource(
                        R.string.chat_invite_link_inactive,
                        info.inactiveReason ?: stringResource(R.string.chat_invite_reason_unavailable),
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                info.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                val meta =
                    listOfNotNull(
                        info.inviterHandle?.let { "Invited by @$it" },
                        info.memberCount?.let { "$it member(s)" },
                    ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        uiState.statusNote?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        uiState.errorNote?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun InviteLinkJoinConfirmButton(
    uiState: InviteJoinUiState,
    clientOpen: Boolean,
    onJoin: () -> Unit,
    onSetup: () -> Unit,
) {
    if (uiState.preview?.active == true && uiState.statusNote == null) {
        Button(
            enabled = !uiState.joining,
            shape = CatbirdCornerShapes.pill,
            modifier = Modifier.heightIn(min = 48.dp),
            onClick = onJoin,
        ) {
            Text(if (uiState.joining) stringResource(R.string.chat_joining) else stringResource(R.string.chat_join_group))
        }
    } else if (!clientOpen && !uiState.loading) {
        Button(
            onClick = onSetup,
            shape = CatbirdCornerShapes.pill,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.chat_enable_encrypted_chat))
        }
    }
}

private fun copyToClipboard(
    context: Context,
    text: String,
) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Group Invite Link", text))
}

private fun shareTextLink(
    context: Context,
    url: String,
) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
    context.startActivity(Intent.createChooser(intent, "Share Group Invite Link"))
}
