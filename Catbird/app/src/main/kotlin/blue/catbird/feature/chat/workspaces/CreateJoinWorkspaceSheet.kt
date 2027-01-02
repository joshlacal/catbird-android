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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet

/**
 * Material 3 Expressive `+` bottom sheet for Workspaces (`Spec §4.2`):
 * 1. **Create Workspace** — 1-tap `groups.catbird.blue` (Option 5A admission JWT) or BYO `group-host`.
 * 2. **Enable Channels on Your Groups** — joined Tidder / ATProtoDrive / BYO Atmosphere Groups
 *    without channels (1-tap Enable for admins; "Ask an admin to enable channels" notice for members).
 * 3. **Join Workspace** — handle/DID lookup or invite link redemption.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateJoinWorkspaceSheet(
    activeTab: CreateJoinWorkspaceTab,
    joinedGroupsWithoutChannels: List<JoinedGroupWithoutChannels>,
    isCreatingWorkspace: Boolean,
    isDiscoveringExternalGroups: Boolean,
    enablingChannelsGroupDid: String?,
    isJoiningWorkspace: Boolean,
    errorMessage: String?,
    onSelectTab: (CreateJoinWorkspaceTab) -> Unit,
    onCreateWorkspace: (CreateWorkspaceForm) -> Unit,
    onEnableChannelsForGroup: (JoinedGroupWithoutChannels) -> Unit,
    onRefreshExternalGroups: () -> Unit,
    onJoinWorkspace: (String) -> Unit,
    onDismiss: () -> Unit,
    needsPermissions: Boolean = false,
    isRequestingPermissions: Boolean = false,
    onAllowAccess: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        CreateJoinWorkspaceSheetContent(
            activeTab = activeTab,
            joinedGroupsWithoutChannels = joinedGroupsWithoutChannels,
            isCreatingWorkspace = isCreatingWorkspace,
            isDiscoveringExternalGroups = isDiscoveringExternalGroups,
            enablingChannelsGroupDid = enablingChannelsGroupDid,
            isJoiningWorkspace = isJoiningWorkspace,
            errorMessage = errorMessage,
            onSelectTab = onSelectTab,
            onCreateWorkspace = onCreateWorkspace,
            onEnableChannelsForGroup = onEnableChannelsForGroup,
            onRefreshExternalGroups = onRefreshExternalGroups,
            onJoinWorkspace = onJoinWorkspace,
            needsPermissions = needsPermissions,
            isRequestingPermissions = isRequestingPermissions,
            onAllowAccess = onAllowAccess,
        )
    }
}

@Composable
internal fun CreateJoinWorkspaceSheetContent(
    activeTab: CreateJoinWorkspaceTab,
    joinedGroupsWithoutChannels: List<JoinedGroupWithoutChannels>,
    isCreatingWorkspace: Boolean,
    isDiscoveringExternalGroups: Boolean,
    enablingChannelsGroupDid: String?,
    isJoiningWorkspace: Boolean,
    errorMessage: String?,
    onSelectTab: (CreateJoinWorkspaceTab) -> Unit,
    onCreateWorkspace: (CreateWorkspaceForm) -> Unit,
    onEnableChannelsForGroup: (JoinedGroupWithoutChannels) -> Unit,
    onRefreshExternalGroups: () -> Unit,
    onJoinWorkspace: (String) -> Unit,
    modifier: Modifier = Modifier,
    needsPermissions: Boolean = false,
    isRequestingPermissions: Boolean = false,
    onAllowAccess: () -> Unit = {},
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("create_join_workspace_sheet"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.workspaces_sheet_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )

        if (!needsPermissions) {
            val tabs = CreateJoinWorkspaceTab.entries
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth(),
            ) {
                tabs.forEachIndexed { index, tab ->
                    val label =
                        when (tab) {
                            CreateJoinWorkspaceTab.CREATE -> stringResource(R.string.workspaces_sheet_tab_create)
                            CreateJoinWorkspaceTab.YOUR_GROUPS -> stringResource(R.string.workspaces_sheet_tab_groups)
                            CreateJoinWorkspaceTab.JOIN -> stringResource(R.string.workspaces_sheet_tab_join)
                        }
                    SegmentedButton(
                        selected = tab == activeTab,
                        onClick = { onSelectTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("workspace_sheet_tab_${tab.name.lowercase()}"),
                    ) {
                        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth().testTag("workspace_sheet_error"),
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (needsPermissions) {
            WorkspacePermissionCard(isRequesting = isRequestingPermissions, onAllowAccess = onAllowAccess)
            return@Column
        }

        when (activeTab) {
            CreateJoinWorkspaceTab.CREATE ->
                CreateWorkspaceTabContent(
                    isCreating = isCreatingWorkspace,
                    onSubmit = onCreateWorkspace,
                )
            CreateJoinWorkspaceTab.YOUR_GROUPS ->
                EnableExternalGroupsTabContent(
                    groups = joinedGroupsWithoutChannels,
                    isLoading = isDiscoveringExternalGroups,
                    enablingGroupDid = enablingChannelsGroupDid,
                    onEnableGroup = onEnableChannelsForGroup,
                    onRefresh = onRefreshExternalGroups,
                )
            CreateJoinWorkspaceTab.JOIN ->
                JoinWorkspaceTabContent(
                    isJoining = isJoiningWorkspace,
                    onJoin = onJoinWorkspace,
                )
        }
    }
}

@Composable
private fun WorkspacePermissionCard(
    isRequesting: Boolean,
    onAllowAccess: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("workspace_permission_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.workspaces_permission_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.workspaces_permission_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onAllowAccess,
            enabled = !isRequesting,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("workspace_allow_access_button"),
        ) {
            if (isRequesting) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(text = stringResource(R.string.workspaces_permission_allow))
        }
    }
}

@Composable
private fun CreateWorkspaceTabContent(
    isCreating: Boolean,
    onSubmit: (CreateWorkspaceForm) -> Unit,
) {
    var displayName by remember { mutableStateOf("") }
    var handle by remember { mutableStateOf("") }
    var handleEditedManually by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    var useCatbirdHost by remember { mutableStateOf(true) }
    var customHostOrigin by remember { mutableStateOf("") }
    var customHostDid by remember { mutableStateOf("") }
    var joinPolicy by remember { mutableStateOf("open") }
    var historyPolicy by remember { mutableStateOf(ChannelHistoryPolicy.SHARED) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = useCatbirdHost,
                onClick = {
                    useCatbirdHost = true
                    if (!handleEditedManually) {
                        handle = MlsWorkspaceBridge.suggestWorkspaceHandle(displayName)
                    }
                },
                label = { Text(text = stringResource(R.string.workspaces_create_host_mode_catbird)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("workspace_host_catbird_chip"),
            )
            FilterChip(
                selected = !useCatbirdHost,
                onClick = { useCatbirdHost = false },
                label = { Text(text = stringResource(R.string.workspaces_create_host_mode_byo)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("workspace_host_byo_chip"),
            )
        }

        if (useCatbirdHost) {
            Text(
                text = stringResource(R.string.workspaces_create_host_catbird_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            OutlinedTextField(
                value = customHostOrigin,
                onValueChange = {
                    customHostOrigin = it
                    if (!handleEditedManually) {
                        handle = MlsWorkspaceBridge.suggestWorkspaceHandle(displayName, it)
                    }
                },
                label = { Text(text = stringResource(R.string.workspaces_create_byo_url_label)) },
                placeholder = { Text(text = stringResource(R.string.workspaces_create_byo_url_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("workspace_byo_host_input"),
            )
            OutlinedTextField(
                value = customHostDid,
                onValueChange = { customHostDid = it },
                label = { Text(text = stringResource(R.string.workspaces_create_byo_did_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        OutlinedTextField(
            value = displayName,
            onValueChange = { next ->
                displayName = next
                if (!handleEditedManually) {
                    val host = if (useCatbirdHost) MlsWorkspaceBridge.DEFAULT_GROUP_HOST_ORIGIN else customHostOrigin
                    handle = MlsWorkspaceBridge.suggestWorkspaceHandle(next, host)
                }
            },
            label = { Text(text = stringResource(R.string.workspaces_create_name_label)) },
            placeholder = { Text(text = stringResource(R.string.workspaces_create_name_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("workspace_create_name_input"),
        )

        OutlinedTextField(
            value = handle,
            onValueChange = {
                handle = it
                handleEditedManually = true
            },
            label = { Text(text = stringResource(R.string.workspaces_create_handle_label)) },
            placeholder = { Text(text = stringResource(R.string.workspaces_create_handle_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("workspace_create_handle_input"),
        )

        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text(text = stringResource(R.string.workspaces_create_description_label)) },
            maxLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = stringResource(R.string.workspaces_create_join_policy_label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val policies =
                listOf(
                    "open" to stringResource(R.string.workspaces_create_join_open),
                    "approval" to stringResource(R.string.workspaces_create_join_approval),
                    "invite" to stringResource(R.string.workspaces_create_join_invite),
                )
            policies.forEach { (value, label) ->
                FilterChip(
                    selected = joinPolicy == value,
                    onClick = { joinPolicy = value },
                    label = { Text(text = label) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        Text(
            text = stringResource(R.string.workspaces_settings_history_policy_label),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = historyPolicy == ChannelHistoryPolicy.SHARED,
                onClick = { historyPolicy = ChannelHistoryPolicy.SHARED },
                label = { Text(text = stringResource(R.string.workspaces_settings_history_shared)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            FilterChip(
                selected = historyPolicy == ChannelHistoryPolicy.FROM_JOIN,
                onClick = { historyPolicy = ChannelHistoryPolicy.FROM_JOIN },
                label = { Text(text = stringResource(R.string.workspaces_settings_history_from_join)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                onSubmit(
                    CreateWorkspaceForm(
                        displayName = displayName,
                        handle = handle,
                        description = description.takeIf { it.isNotBlank() },
                        joinPolicy = joinPolicy,
                        useCatbirdHost = useCatbirdHost,
                        customHostOrigin = customHostOrigin,
                        customHostDid = customHostDid,
                        defaultHistoryVisibility = historyPolicy,
                    ),
                )
            },
            enabled = !isCreating && displayName.isNotBlank() && handle.isNotBlank() && (useCatbirdHost || customHostOrigin.isNotBlank()),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("workspace_create_submit"),
        ) {
            if (isCreating) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(text = stringResource(R.string.workspaces_creating_label))
            } else {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(text = stringResource(R.string.workspaces_create_submit_cta))
            }
        }
    }
}

@Composable
private fun EnableExternalGroupsTabContent(
    groups: List<JoinedGroupWithoutChannels>,
    isLoading: Boolean,
    enablingGroupDid: String?,
    onEnableGroup: (JoinedGroupWithoutChannels) -> Unit,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.workspaces_external_groups_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (isLoading && groups.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (groups.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Groups,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.workspaces_external_groups_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onRefresh,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.workspaces_external_groups_refresh))
                    }
                }
            }
        } else {
            groups.forEach { group ->
                val isEnabling = enablingGroupDid == group.groupDid
                val hostBadge = formatByoHostBadge(group.hostOrigin) ?: "groups.catbird.blue"
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().testTag("external_group_card_${group.groupDid}"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "@${group.handle.removePrefix("@")} · $hostBadge",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = stringResource(R.string.workspaces_member_count_label, group.memberCount.toInt()),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (group.viewerIsAdmin) {
                            Button(
                                onClick = { onEnableGroup(group) },
                                enabled = !isEnabling,
                                shape = CircleShape,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("enable_channels_button_${group.groupDid}"),
                            ) {
                                if (isEnabling) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(text = stringResource(R.string.workspaces_enable_channels_cta))
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .testTag("ask_admin_notice_${group.groupDid}"),
                            ) {
                                Text(
                                    text = stringResource(R.string.workspaces_ask_admin_notice),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JoinWorkspaceTabContent(
    isJoining: Boolean,
    onJoin: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(text = stringResource(R.string.workspaces_join_input_label)) },
            placeholder = { Text(text = stringResource(R.string.workspaces_join_input_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("workspace_join_input"),
        )
        Text(
            text = stringResource(R.string.workspaces_join_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { onJoin(query) },
            enabled = !isJoining && query.isNotBlank(),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("workspace_join_submit"),
        ) {
            if (isJoining) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            } else {
                Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text = stringResource(R.string.workspaces_join_submit_cta))
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 640)
@Composable
private fun CreateJoinWorkspaceSheetYourGroupsPreview() {
    val sampleExternalGroups =
        listOf(
            JoinedGroupWithoutChannels(
                groupDid = "did:plc:tidderforum000000000001",
                handle = "photography.groups.tidder.online",
                displayName = "ATProto Photography",
                description = "Community photography",
                hostOrigin = "https://groups.tidder.online",
                hostDid = "did:web:groups.tidder.online",
                memberCount = 86uL,
                viewerRoles = listOf("admin"),
                viewerIsAdmin = true,
            ),
            JoinedGroupWithoutChannels(
                groupDid = "did:plc:drivegroup0000000000002",
                handle = "docs.groups.atprotodrive.app",
                displayName = "Team Drive Docs",
                description = "Shared files",
                hostOrigin = "https://groups.atprotodrive.app",
                hostDid = "did:web:groups.atprotodrive.app",
                memberCount = 19uL,
                viewerRoles = listOf("member"),
                viewerIsAdmin = false,
            ),
        )
    CatbirdTheme(dynamicColor = false) {
        Surface {
            CreateJoinWorkspaceSheetContent(
                activeTab = CreateJoinWorkspaceTab.YOUR_GROUPS,
                joinedGroupsWithoutChannels = sampleExternalGroups,
                isCreatingWorkspace = false,
                isDiscoveringExternalGroups = false,
                enablingChannelsGroupDid = null,
                isJoiningWorkspace = false,
                errorMessage = null,
                onSelectTab = {},
                onCreateWorkspace = {},
                onEnableChannelsForGroup = {},
                onRefreshExternalGroups = {},
                onJoinWorkspace = {},
            )
        }
    }
}
