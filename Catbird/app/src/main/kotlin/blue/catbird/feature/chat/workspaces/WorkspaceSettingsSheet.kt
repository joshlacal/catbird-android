package blue.catbird.feature.chat.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceDriftReport
import blue.catbird.mls.WorkspaceSummary
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

/**
 * Material 3 Expressive modal bottom sheet for managing a Workspace:
 * - Workspace summary (handle, host origin, member count, viewer MLS role)
 * - Creating categories & `#channels` (with `postPolicy`, `historyPolicy`, private/role-gated Space)
 * - Moving a channel between categories (`updateChannelCategory`)
 * - Inspecting & reconciling `GroupRosterReconciler` channel drift (`Spec §5.5`, `§9.4`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceSettingsSheet(
    workspace: WorkspaceSummary,
    driftReportsByConversationId: Map<String, WorkspaceDriftReport>,
    reconcilingConversationIds: Set<String>,
    isMutating: Boolean,
    errorMessage: String?,
    onCreateCategory: (String) -> Unit,
    onCreateChannel: (CreateChannelForm) -> Unit,
    onUpdateChannelCategory: (ChannelRecordDto, String?) -> Unit,
    onInspectChannelDrift: (ChannelRecordDto) -> Unit,
    onReconcileChannel: (ChannelRecordDto) -> Unit,
    onDismiss: () -> Unit,
    od1cEnforcementEnabled: Boolean = false,
    isUpdatingOd1cEnforcement: Boolean = false,
    bindingConversationIds: Set<String> = emptySet(),
    strippingSecretConversationIds: Set<String> = emptySet(),
    onToggleOd1cEnforcement: (Boolean) -> Unit = {},
    onSetChannelWorkspaceBinding: (ChannelRecordDto) -> Unit = {},
    onStripChannelInviteSecret: (ChannelRecordDto) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        WorkspaceSettingsSheetContent(
            workspace = workspace,
            driftReportsByConversationId = driftReportsByConversationId,
            reconcilingConversationIds = reconcilingConversationIds,
            isMutating = isMutating,
            errorMessage = errorMessage,
            onCreateCategory = onCreateCategory,
            onCreateChannel = onCreateChannel,
            onUpdateChannelCategory = onUpdateChannelCategory,
            onInspectChannelDrift = onInspectChannelDrift,
            onReconcileChannel = onReconcileChannel,
            od1cEnforcementEnabled = od1cEnforcementEnabled,
            isUpdatingOd1cEnforcement = isUpdatingOd1cEnforcement,
            bindingConversationIds = bindingConversationIds,
            strippingSecretConversationIds = strippingSecretConversationIds,
            onToggleOd1cEnforcement = onToggleOd1cEnforcement,
            onSetChannelWorkspaceBinding = onSetChannelWorkspaceBinding,
            onStripChannelInviteSecret = onStripChannelInviteSecret,
        )
    }
}

@Composable
internal fun WorkspaceSettingsSheetContent(
    workspace: WorkspaceSummary,
    driftReportsByConversationId: Map<String, WorkspaceDriftReport>,
    reconcilingConversationIds: Set<String>,
    isMutating: Boolean,
    errorMessage: String?,
    onCreateCategory: (String) -> Unit,
    onCreateChannel: (CreateChannelForm) -> Unit,
    onUpdateChannelCategory: (ChannelRecordDto, String?) -> Unit,
    onInspectChannelDrift: (ChannelRecordDto) -> Unit,
    onReconcileChannel: (ChannelRecordDto) -> Unit,
    modifier: Modifier = Modifier,
    od1cEnforcementEnabled: Boolean = false,
    isUpdatingOd1cEnforcement: Boolean = false,
    bindingConversationIds: Set<String> = emptySet(),
    strippingSecretConversationIds: Set<String> = emptySet(),
    onToggleOd1cEnforcement: (Boolean) -> Unit = {},
    onSetChannelWorkspaceBinding: (ChannelRecordDto) -> Unit = {},
    onStripChannelInviteSecret: (ChannelRecordDto) -> Unit = {},
) {
    val isAdmin = workspace.viewerMlsRole == MemberRole.ADMIN
    val canManageRoster = isAdmin || workspace.viewerMlsRole == MemberRole.MODERATOR

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("workspace_settings_sheet"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = workspace.displayName,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "@${workspace.handle.removePrefix("@")} · ${formatWorkspaceHostLabel(workspace.hostOrigin)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (isAdmin) {
            ChannelOd1cEnforcementCard(
                enabled = od1cEnforcementEnabled,
                isUpdating = isUpdatingOd1cEnforcement,
                onToggle = onToggleOd1cEnforcement,
            )
            WorkspaceSettingsCategorySection(
                isMutating = isMutating,
                onCreateCategory = onCreateCategory,
            )
            WorkspaceSettingsCreateChannelSection(
                workspace = workspace,
                isMutating = isMutating,
                onCreateChannel = onCreateChannel,
            )
        }

        if (canManageRoster && workspace.channels.isNotEmpty()) {
            WorkspaceSettingsChannelRosterSection(
                workspace = workspace,
                isAdmin = isAdmin,
                driftReportsByConversationId = driftReportsByConversationId,
                reconcilingConversationIds = reconcilingConversationIds,
                bindingConversationIds = bindingConversationIds,
                strippingSecretConversationIds = strippingSecretConversationIds,
                onUpdateChannelCategory = onUpdateChannelCategory,
                onInspectChannelDrift = onInspectChannelDrift,
                onReconcileChannel = onReconcileChannel,
                onSetChannelWorkspaceBinding = onSetChannelWorkspaceBinding,
                onStripChannelInviteSecret = onStripChannelInviteSecret,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun WorkspaceSettingsCategorySection(
    isMutating: Boolean,
    onCreateCategory: (String) -> Unit,
) {
    var newCategoryName by remember { mutableStateOf("") }
    HorizontalDivider()
    Text(
        text = stringResource(R.string.workspaces_settings_new_category),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = newCategoryName,
            onValueChange = { newCategoryName = it },
            label = { Text(text = stringResource(R.string.workspaces_settings_category_name_label)) },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("settings_new_category_input"),
        )
        Button(
            onClick = {
                onCreateCategory(newCategoryName)
                newCategoryName = ""
            },
            enabled = !isMutating && newCategoryName.isNotBlank(),
            modifier = Modifier.heightIn(min = 52.dp).testTag("settings_create_category_cta"),
        ) {
            Text(text = stringResource(R.string.workspaces_create_action))
        }
    }
}

@Composable
private fun WorkspaceSettingsCreateChannelSection(
    workspace: WorkspaceSummary,
    isMutating: Boolean,
    onCreateChannel: (CreateChannelForm) -> Unit,
) {
    var newChannelName by remember { mutableStateOf("") }
    var newChannelTopic by remember { mutableStateOf("") }
    var selectedCategoryRkey by remember { mutableStateOf<String?>(workspace.categories.firstOrNull()?.rkey) }
    var selectedPostPolicy by remember { mutableStateOf(ChannelPostPolicy.ALL_MEMBERS) }
    var selectedHistoryVisibility by remember {
        mutableStateOf<ChannelHistoryVisibilityDto>(ChannelHistoryVisibilityDto.Shared)
    }
    var isPrivateChannel by remember { mutableStateOf(false) }
    var allowedRolesText by remember { mutableStateOf("moderator") }

    HorizontalDivider()
    Text(
        text = stringResource(R.string.workspaces_settings_new_channel),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
    OutlinedTextField(
        value = newChannelName,
        onValueChange = { newChannelName = it },
        label = { Text(text = stringResource(R.string.workspaces_settings_channel_name_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("settings_new_channel_input"),
    )
    OutlinedTextField(
        value = newChannelTopic,
        onValueChange = { newChannelTopic = it },
        label = { Text(text = stringResource(R.string.workspaces_settings_channel_topic_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    if (workspace.categories.isNotEmpty()) {
        Text(
            text = stringResource(R.string.workspaces_settings_channel_category_label),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selectedCategoryRkey == null,
                onClick = { selectedCategoryRkey = null },
                label = { Text(text = stringResource(R.string.workspaces_settings_channel_no_category)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            workspace.categories.take(3).forEach { cat ->
                FilterChip(
                    selected = selectedCategoryRkey == cat.rkey,
                    onClick = { selectedCategoryRkey = cat.rkey },
                    label = { Text(text = cat.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }

    ChannelPolicyChipsRow(
        selectedPostPolicy = selectedPostPolicy,
        onSelectPostPolicy = { selectedPostPolicy = it },
    )

    ChannelHistoryVisibilityPicker(
        selectedVisibility = selectedHistoryVisibility,
        onSelectVisibility = { selectedHistoryVisibility = it },
        enabled = !isMutating,
    )

    // Single accessible toggleable choice row (`DESIGN.md` accessibility contract).
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(
                    value = isPrivateChannel,
                    role = Role.Switch,
                    onValueChange = { isPrivateChannel = it },
                ).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = stringResource(R.string.workspaces_settings_channel_private_toggle),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(R.string.workspaces_settings_channel_private_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = isPrivateChannel, onCheckedChange = null)
    }

    if (isPrivateChannel) {
        OutlinedTextField(
            value = allowedRolesText,
            onValueChange = { allowedRolesText = it },
            label = { Text(text = stringResource(R.string.workspaces_settings_channel_roles_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Button(
        onClick = {
            val roles =
                if (isPrivateChannel) {
                    allowedRolesText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
            val (resolvedHistoryPolicy, _) =
                MlsChannelArchiveBridge.toChannelHistoryPolicyPair(selectedHistoryVisibility)
            onCreateChannel(
                CreateChannelForm(
                    name = newChannelName,
                    topic = newChannelTopic.takeIf { it.isNotBlank() },
                    categoryRkey = selectedCategoryRkey,
                    postPolicy = selectedPostPolicy,
                    historyPolicy = resolvedHistoryPolicy,
                    historyVisibility = selectedHistoryVisibility,
                    unlisted = isPrivateChannel,
                    allowedRoles = roles,
                ),
            )
            newChannelName = ""
            newChannelTopic = ""
        },
        enabled = !isMutating && newChannelName.isNotBlank(),
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_create_channel_cta"),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text = stringResource(R.string.workspaces_create_channel_cta))
    }
}

@Composable
private fun ChannelPolicyChipsRow(
    selectedPostPolicy: ChannelPostPolicy,
    onSelectPostPolicy: (ChannelPostPolicy) -> Unit,
) {
    Text(
        text = stringResource(R.string.workspaces_settings_post_policy_label),
        style = MaterialTheme.typography.labelLarge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = selectedPostPolicy == ChannelPostPolicy.ALL_MEMBERS,
            onClick = { onSelectPostPolicy(ChannelPostPolicy.ALL_MEMBERS) },
            label = { Text(text = stringResource(R.string.workspaces_settings_post_policy_all)) },
            modifier = Modifier.heightIn(min = 48.dp),
        )
        FilterChip(
            selected = selectedPostPolicy == ChannelPostPolicy.MODERATORS_AND_ADMINS,
            onClick = { onSelectPostPolicy(ChannelPostPolicy.MODERATORS_AND_ADMINS) },
            label = { Text(text = stringResource(R.string.workspaces_settings_post_policy_mods)) },
            modifier = Modifier.heightIn(min = 48.dp),
        )
        FilterChip(
            selected = selectedPostPolicy == ChannelPostPolicy.ADMINS_ONLY,
            onClick = { onSelectPostPolicy(ChannelPostPolicy.ADMINS_ONLY) },
            label = { Text(text = stringResource(R.string.workspaces_settings_post_policy_admins)) },
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

@Composable
private fun WorkspaceSettingsChannelRosterSection(
    workspace: WorkspaceSummary,
    isAdmin: Boolean,
    driftReportsByConversationId: Map<String, WorkspaceDriftReport>,
    reconcilingConversationIds: Set<String>,
    bindingConversationIds: Set<String>,
    strippingSecretConversationIds: Set<String>,
    onUpdateChannelCategory: (ChannelRecordDto, String?) -> Unit,
    onInspectChannelDrift: (ChannelRecordDto) -> Unit,
    onReconcileChannel: (ChannelRecordDto) -> Unit,
    onSetChannelWorkspaceBinding: (ChannelRecordDto) -> Unit,
    onStripChannelInviteSecret: (ChannelRecordDto) -> Unit,
) {
    HorizontalDivider()
    Text(
        text = stringResource(R.string.workspaces_settings_reconcile_heading),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
    workspace.channels.forEach { channel ->
        WorkspaceSettingsChannelCard(
            workspace = workspace,
            channel = channel,
            isAdmin = isAdmin,
            drift = driftReportsByConversationId[channel.conversationId],
            isReconciling = channel.conversationId in reconcilingConversationIds,
            isBinding = channel.conversationId in bindingConversationIds,
            isStrippingSecret = channel.conversationId in strippingSecretConversationIds,
            onUpdateChannelCategory = onUpdateChannelCategory,
            onInspectChannelDrift = onInspectChannelDrift,
            onReconcileChannel = onReconcileChannel,
            onSetChannelWorkspaceBinding = onSetChannelWorkspaceBinding,
            onStripChannelInviteSecret = onStripChannelInviteSecret,
        )
    }
}

@Composable
private fun WorkspaceSettingsChannelCard(
    workspace: WorkspaceSummary,
    channel: ChannelRecordDto,
    isAdmin: Boolean,
    drift: WorkspaceDriftReport?,
    isReconciling: Boolean,
    isBinding: Boolean,
    isStrippingSecret: Boolean,
    onUpdateChannelCategory: (ChannelRecordDto, String?) -> Unit,
    onInspectChannelDrift: (ChannelRecordDto) -> Unit,
    onReconcileChannel: (ChannelRecordDto) -> Unit,
    onSetChannelWorkspaceBinding: (ChannelRecordDto) -> Unit,
    onStripChannelInviteSecret: (ChannelRecordDto) -> Unit,
) {
    val hasDrift =
        drift != null &&
            (
                drift.membersToRemove.isNotEmpty() ||
                    drift.roleUpdates.isNotEmpty() ||
                    drift.inviteLinkRotationNeeded ||
                    drift.affectedUnjoinedChannels.isNotEmpty()
            )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("settings_channel_reconcile_${channel.rkey}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "#${channel.name}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedButton(
                    onClick = { onInspectChannelDrift(channel) },
                    enabled = !isReconciling,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = stringResource(R.string.workspaces_settings_check_drift_cta))
                }
            }

            if (drift != null) {
                ChannelDriftStatusBlock(
                    drift = drift,
                    hasDrift = hasDrift,
                    isReconciling = isReconciling,
                    onReconcile = { onReconcileChannel(channel) },
                )
            }

            if (isAdmin) {
                ChannelOd1cAdminActionsBlock(
                    channel = channel,
                    isBinding = isBinding,
                    isStrippingSecret = isStrippingSecret,
                    onBindChannel = { onSetChannelWorkspaceBinding(channel) },
                    onStripSecret = { onStripChannelInviteSecret(channel) },
                )
            }

            if (isAdmin && workspace.categories.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.workspaces_settings_move_category_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    workspace.categories.take(3).forEach { cat ->
                        FilterChip(
                            selected = channel.categoryRkey == cat.rkey,
                            onClick = { onUpdateChannelCategory(channel, cat.rkey) },
                            label = { Text(text = cat.name, maxLines = 1) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelOd1cAdminActionsBlock(
    channel: ChannelRecordDto,
    isBinding: Boolean,
    isStrippingSecret: Boolean,
    onBindChannel: () -> Unit,
    onStripSecret: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
            onClick = onBindChannel,
            enabled = !isBinding,
            shape = CircleShape,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_bind_channel_${channel.rkey}"),
        ) {
            if (isBinding) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(text = stringResource(R.string.workspaces_od1c_binding_channel))
            } else {
                Text(text = stringResource(R.string.workspaces_od1c_bind_channel_cta))
            }
        }
        if (!channel.inviteSecret.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.workspaces_od1c_legacy_secret_badge),
                style = MaterialTheme.typography.labelSmall,
                color = LocalCatbirdSemanticColors.current.warning,
            )
            OutlinedButton(
                onClick = onStripSecret,
                enabled = !isStrippingSecret,
                shape = CircleShape,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("settings_strip_secret_${channel.rkey}"),
            ) {
                if (isStrippingSecret) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(text = stringResource(R.string.workspaces_od1c_stripping_secret))
                } else {
                    Text(text = stringResource(R.string.workspaces_od1c_strip_secret_cta))
                }
            }
        }
    }
}

@Composable
private fun ChannelDriftStatusBlock(
    drift: WorkspaceDriftReport,
    hasDrift: Boolean,
    isReconciling: Boolean,
    onReconcile: () -> Unit,
) {
    if (!hasDrift) {
        Text(
            text = stringResource(R.string.workspaces_drift_up_to_date),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        text =
            stringResource(
                R.string.workspaces_drift_banner_summary,
                drift.membersToRemove.size,
                drift.roleUpdates.size,
                drift.affectedUnjoinedChannels.size,
            ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
    Button(
        onClick = onReconcile,
        enabled = !isReconciling,
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        if (isReconciling) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(text = stringResource(R.string.workspaces_drift_syncing))
        } else {
            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text = stringResource(R.string.workspaces_drift_sync_cta))
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun WorkspaceSettingsSheetPreview() {
    val sampleWorkspace =
        WorkspaceSummary(
            groupDid = "did:plc:catbirdteam000000000001",
            handle = "design.groups.catbird.blue",
            displayName = "Catbird Design",
            description = "Design & Engineering",
            hostOrigin = "https://groups.catbird.blue",
            hostDid = "did:web:groups.catbird.blue",
            memberCount = 42uL,
            viewerRoles = listOf("admin"),
            viewerMlsRole = MemberRole.ADMIN,
            config =
                WorkspaceConfigDto(
                    defaultSequencerDid = "did:web:chat.catbird.blue",
                    archiveIndexerDid = null,
                    defaultChannelSpace = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                    defaultChannelId = "convo-general",
                    defaultHistoryVisibility = "shared",
                    createdAt = "2026-12-28T00:00:00Z",
                ),
            categories = listOf(CategoryRecordDto("cat-core", "Core", 100L, false, "2026-12-28T00:00:00Z")),
            channels =
                listOf(
                    ChannelRecordDto(
                        rkey = "ch-general",
                        spaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                        channelMode = "mls",
                        conversationId = "convo-general",
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-core",
                        name = "general",
                        topic = "Daily coordination",
                        order = 100L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = ChannelPostPolicy.ALL_MEMBERS,
                        inviteLinkId = null,
                        inviteSecret = null,
                        inviteMode = null,
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = WorkspaceBindingStatus.Verified,
                    ),
                ),
        )
    CatbirdTheme(dynamicColor = false) {
        Surface {
            WorkspaceSettingsSheetContent(
                workspace = sampleWorkspace,
                driftReportsByConversationId =
                    mapOf(
                        "convo-general" to
                            WorkspaceDriftReport(
                                groupDid = sampleWorkspace.groupDid,
                                conversationId = "convo-general",
                                channelSpaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                                channelRkey = "ch-general",
                                bindingStatus = WorkspaceBindingStatus.Verified,
                                membersToRemove = listOf("did:plc:ejected000000000000001"),
                                roleUpdates = emptyList(),
                                inviteLinkRotationNeeded = true,
                                affectedUnjoinedChannels = listOf("convo-eng"),
                            ),
                    ),
                reconcilingConversationIds = emptySet(),
                isMutating = false,
                errorMessage = null,
                onCreateCategory = {},
                onCreateChannel = {},
                onUpdateChannelCategory = { _, _ -> },
                onInspectChannelDrift = {},
                onReconcileChannel = {},
            )
        }
    }
}
