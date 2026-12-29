package blue.catbird.feature.chat.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelHistoryPolicy
import blue.catbird.mls.ChannelPostPolicy
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceConfigDto
import blue.catbird.mls.WorkspaceSummary
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.insets.CatbirdWindowInsets

/**
 * Material 3 Expressive Category & `#channel` sidebar/screen for the selected Atmosphere Group
 * Workspace (`Spec §4.1`, `§4.2`, `§9.2`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceChannelListScreen(
    workspace: WorkspaceSummary?,
    unenabledGroup: JoinedGroupWithoutChannels?,
    sessionState: WorkspaceSessionState,
    collapsedCategoryRkeys: Set<String>,
    unreadCountByConversationId: Map<String, Int>,
    joinedConversationIds: Set<String>,
    selectedConversationId: String?,
    hostErrorMessage: String?,
    isRefreshing: Boolean,
    isEnablingChannels: Boolean,
    onRefresh: () -> Unit,
    onToggleCategory: (String) -> Unit,
    onChannelClick: (WorkspaceSummary, ChannelRecordDto) -> Unit,
    onOpenSettings: () -> Unit,
    onEnableChannelsForGroup: (JoinedGroupWithoutChannels) -> Unit,
    modifier: Modifier = Modifier,
    onSignInApprovingMember: ((String) -> Unit)? = null,
    od1cEnforcementEnabled: Boolean = false,
    pendingJoinRequestConversationIds: Set<String> = emptySet(),
    spacesUnsupportedError: String? = null,
) {
    val headerTitle =
        resolveChannelScreenHeaderTitle(
            workspace = workspace,
            unenabledGroup = unenabledGroup,
            sessionState = sessionState,
            fallbackTitle = stringResource(R.string.workspaces_title),
        )
    val headerHandle = workspace?.handle ?: unenabledGroup?.handle
    val canAdminWorkspace = workspace?.viewerMlsRole == MemberRole.ADMIN

    Scaffold(
        modifier = modifier.fillMaxSize().testTag("workspace_channel_list_screen"),
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            WorkspaceChannelTopBar(
                headerTitle = headerTitle,
                headerHandle = headerHandle,
                hasWorkspace = workspace != null,
                canAdminWorkspace = canAdminWorkspace,
                onOpenSettings = onOpenSettings,
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
        ) {
            WorkspaceChannelScreenBody(
                workspace = workspace,
                unenabledGroup = unenabledGroup,
                sessionState = sessionState,
                collapsedCategoryRkeys = collapsedCategoryRkeys,
                unreadCountByConversationId = unreadCountByConversationId,
                joinedConversationIds = joinedConversationIds,
                selectedConversationId = selectedConversationId,
                hostErrorMessage = hostErrorMessage,
                isEnablingChannels = isEnablingChannels,
                canAdminWorkspace = canAdminWorkspace,
                onRefresh = onRefresh,
                onToggleCategory = onToggleCategory,
                onChannelClick = onChannelClick,
                onOpenSettings = onOpenSettings,
                onEnableChannelsForGroup = onEnableChannelsForGroup,
                onSignInApprovingMember = onSignInApprovingMember,
                od1cEnforcementEnabled = od1cEnforcementEnabled,
                pendingJoinRequestConversationIds = pendingJoinRequestConversationIds,
                spacesUnsupportedError = spacesUnsupportedError,
            )
        }
    }
}

private fun resolveChannelScreenHeaderTitle(
    workspace: WorkspaceSummary?,
    unenabledGroup: JoinedGroupWithoutChannels?,
    sessionState: WorkspaceSessionState,
    fallbackTitle: String,
): String =
    workspace?.displayName
        ?: unenabledGroup?.displayName
        ?: (sessionState as? WorkspaceSessionState.ActingAsGroupRouted)?.groupHandle
        ?: (sessionState as? WorkspaceSessionState.ActingAsGroupMemberSignInRequired)?.groupHandle
        ?: fallbackTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceChannelTopBar(
    headerTitle: String,
    headerHandle: String?,
    hasWorkspace: Boolean,
    canAdminWorkspace: Boolean,
    onOpenSettings: () -> Unit,
) {
    TopAppBar(
        windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
        title = {
            Column {
                Text(
                    text = headerTitle,
                    style = expressiveTopAppBarTitleStyle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!headerHandle.isNullOrBlank()) {
                    Text(
                        text = "@${headerHandle.removePrefix("@")}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        actions = {
            if (hasWorkspace) {
                if (canAdminWorkspace) {
                    val newChannelCd = stringResource(R.string.workspaces_create_channel_cta)
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("workspace_new_channel_action"),
                    ) {
                        Icon(imageVector = Icons.Filled.Add, contentDescription = newChannelCd)
                    }
                }
                val settingsCd = stringResource(R.string.workspaces_settings_title)
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("workspace_settings_button"),
                ) {
                    Icon(imageVector = Icons.Filled.Settings, contentDescription = settingsCd)
                }
            }
        },
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
    )
}

@Composable
private fun WorkspaceChannelScreenBody(
    workspace: WorkspaceSummary?,
    unenabledGroup: JoinedGroupWithoutChannels?,
    sessionState: WorkspaceSessionState,
    collapsedCategoryRkeys: Set<String>,
    unreadCountByConversationId: Map<String, Int>,
    joinedConversationIds: Set<String>,
    selectedConversationId: String?,
    hostErrorMessage: String?,
    isEnablingChannels: Boolean,
    canAdminWorkspace: Boolean,
    onRefresh: () -> Unit,
    onToggleCategory: (String) -> Unit,
    onChannelClick: (WorkspaceSummary, ChannelRecordDto) -> Unit,
    onOpenSettings: () -> Unit,
    onEnableChannelsForGroup: (JoinedGroupWithoutChannels) -> Unit,
    onSignInApprovingMember: ((String) -> Unit)?,
    od1cEnforcementEnabled: Boolean,
    pendingJoinRequestConversationIds: Set<String>,
    spacesUnsupportedError: String?,
) {
    when {
        sessionState is WorkspaceSessionState.ActingAsGroupMemberSignInRequired -> {
            ApprovingMemberSignInCard(
                session = sessionState,
                onSignInClick = { onSignInApprovingMember?.invoke(sessionState.memberDid) },
            )
        }

        workspace == null && unenabledGroup != null -> {
            UnenabledGroupChannelsCard(
                group = unenabledGroup,
                isEnabling = isEnablingChannels,
                onEnableClick = { onEnableChannelsForGroup(unenabledGroup) },
            )
        }

        workspace == null -> {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.workspaces_channel_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        else -> {
            WorkspaceActiveChannelList(
                workspace = workspace,
                sessionState = sessionState,
                collapsedCategoryRkeys = collapsedCategoryRkeys,
                unreadCountByConversationId = unreadCountByConversationId,
                joinedConversationIds = joinedConversationIds,
                selectedConversationId = selectedConversationId,
                hostErrorMessage = hostErrorMessage,
                canAdminWorkspace = canAdminWorkspace,
                onRefresh = onRefresh,
                onToggleCategory = onToggleCategory,
                onChannelClick = onChannelClick,
                onOpenSettings = onOpenSettings,
                od1cEnforcementEnabled = od1cEnforcementEnabled,
                pendingJoinRequestConversationIds = pendingJoinRequestConversationIds,
                spacesUnsupportedError = spacesUnsupportedError,
            )
        }
    }
}

@Composable
private fun WorkspaceActiveChannelList(
    workspace: WorkspaceSummary,
    sessionState: WorkspaceSessionState,
    collapsedCategoryRkeys: Set<String>,
    unreadCountByConversationId: Map<String, Int>,
    joinedConversationIds: Set<String>,
    selectedConversationId: String?,
    hostErrorMessage: String?,
    canAdminWorkspace: Boolean,
    onRefresh: () -> Unit,
    onToggleCategory: (String) -> Unit,
    onChannelClick: (WorkspaceSummary, ChannelRecordDto) -> Unit,
    onOpenSettings: () -> Unit,
    od1cEnforcementEnabled: Boolean,
    pendingJoinRequestConversationIds: Set<String>,
    spacesUnsupportedError: String?,
) {
    val byoHostBadge = formatByoHostBadge(workspace.hostOrigin)
    val sections =
        remember(workspace.categories, workspace.channels, collapsedCategoryRkeys) {
            groupChannelsByCategory(workspace, collapsedCategoryRkeys)
        }
    LazyColumn(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize().testTag("workspace_channels_lazy_column"),
    ) {
        item(key = "workspace_metadata_chips") {
            WorkspaceMetadataStrip(
                workspace = workspace,
                byoHostBadge = byoHostBadge,
                sessionState = sessionState,
            )
        }

        if (!hostErrorMessage.isNullOrBlank()) {
            item(key = "workspace_host_unreachable_banner") {
                WorkspaceHostUnreachableBanner(
                    hostLabel = formatWorkspaceHostLabel(workspace.hostOrigin),
                    onRetry = onRefresh,
                )
            }
        }

        if (!spacesUnsupportedError.isNullOrBlank()) {
            item(key = "workspace_spaces_unsupported_banner") {
                SpacesUnsupportedByPdsBanner(detailMessage = spacesUnsupportedError)
            }
        }

        if (workspace.channels.isEmpty()) {
            item(key = "workspace_channels_empty") {
                WorkspaceEmptyChannelsCard(
                    canCreate = canAdminWorkspace,
                    onCreateChannel = onOpenSettings,
                )
            }
        } else {
            for (section in sections) {
                val categoryKey = section.category?.rkey ?: "uncategorized"
                item(key = "cat_header_$categoryKey") {
                    CategorySectionHeader(
                        title = section.category?.name ?: stringResource(R.string.workspaces_channel_uncategorized),
                        isCollapsed = section.isCollapsed,
                        collapsible = section.category != null,
                        onClick = { section.category?.let { onToggleCategory(it.rkey) } },
                    )
                }
                item(key = "cat_items_$categoryKey") {
                    AnimatedVisibility(
                        visible = !section.isCollapsed,
                        enter = CatbirdMotionTransitions.expandVerticallyEnter(),
                        exit = CatbirdMotionTransitions.shrinkVerticallyExit(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            section.channels.forEach { channel ->
                                WorkspaceChannelRow(
                                    channel = channel,
                                    isSelected = channel.conversationId == selectedConversationId,
                                    isJoined = channel.conversationId in joinedConversationIds,
                                    isJoinRequested = channel.conversationId in pendingJoinRequestConversationIds,
                                    od1cEnforcementEnabled = od1cEnforcementEnabled,
                                    unreadCount = unreadCountByConversationId[channel.conversationId] ?: 0,
                                    onClick = { onChannelClick(workspace, channel) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveChannelLeadingIcon(channel: ChannelRecordDto): ImageVector {
    val isPrivateSpace = !channel.spaceUri.endsWith("/${MlsWorkspaceBridge.DEFAULT_CHANNELS_SKEY}")
    return when {
        channel.archived -> Icons.Filled.Archive
        isPrivateSpace -> Icons.Filled.Lock
        channel.postPolicy != ChannelPostPolicy.ALL_MEMBERS -> Icons.Filled.Campaign
        else -> Icons.Filled.Tag
    }
}

@Composable
private fun WorkspaceChannelRow(
    channel: ChannelRecordDto,
    isSelected: Boolean,
    isJoined: Boolean,
    isJoinRequested: Boolean,
    od1cEnforcementEnabled: Boolean,
    unreadCount: Int,
    onClick: () -> Unit,
) {
    val rowBg =
        when {
            isSelected -> MaterialTheme.colorScheme.secondaryContainer
            unreadCount > 0 -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }
    val rowContentColor =
        if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
    val iconTint =
        if (isSelected || unreadCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = rowBg,
        contentColor = rowContentColor,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    selected = isSelected
                    contentDescription = "#${channel.name}"
                }.testTag("workspace_channel_row_${channel.rkey}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = resolveChannelLeadingIcon(channel),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
            WorkspaceChannelRowLabel(
                channel = channel,
                emphasize = unreadCount > 0 || isSelected,
                modifier = Modifier.weight(1f),
            )
            WorkspaceChannelRowTrailing(
                channel = channel,
                isJoined = isJoined,
                isJoinRequested = isJoinRequested,
                od1cEnforcementEnabled = od1cEnforcementEnabled,
                unreadCount = unreadCount,
                onJoinClick = onClick,
            )
        }
    }
}

@Composable
private fun WorkspaceChannelRowLabel(
    channel: ChannelRecordDto,
    emphasize: Boolean,
    modifier: Modifier = Modifier,
) {
    val hasBindingWarning = channel.bindingStatus !is WorkspaceBindingStatus.Verified
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (hasBindingWarning) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(15.dp),
                )
            }
            if (channel.archived) {
                Text(
                    text = stringResource(R.string.workspaces_channel_archived_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val topic = channel.topic
        if (!topic.isNullOrBlank()) {
            Text(
                text = topic,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WorkspaceChannelRowTrailing(
    channel: ChannelRecordDto,
    isJoined: Boolean,
    isJoinRequested: Boolean,
    od1cEnforcementEnabled: Boolean,
    unreadCount: Int,
    onJoinClick: () -> Unit,
) {
    if (!isJoined && isJoinRequested) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.testTag("workspace_channel_requested_badge_${channel.rkey}"),
        ) {
            Text(
                text = stringResource(R.string.workspaces_od1c_join_requested_badge),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    } else if (!isJoined && channel.inviteMode.equals("approvalRequired", ignoreCase = true)) {
        AssistChip(
            onClick = onJoinClick,
            label = { Text(text = stringResource(R.string.workspaces_od1c_request_join_action)) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("workspace_channel_request_join_${channel.rkey}"),
        )
    } else if (!isJoined && shouldShowChannelJoinChip(channel, od1cEnforcementEnabled)) {
        AssistChip(
            onClick = onJoinClick,
            label = { Text(text = stringResource(R.string.workspaces_channel_join_action)) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("workspace_channel_join_${channel.rkey}"),
        )
    } else if (unreadCount > 0) {
        Badge(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            Text(text = if (unreadCount > 99) "99+" else unreadCount.toString())
        }
    }
}

private fun shouldShowChannelJoinChip(
    channel: ChannelRecordDto,
    od1cEnforcementEnabled: Boolean,
): Boolean = od1cEnforcementEnabled || !channel.inviteLinkId.isNullOrBlank() || channel.inviteSecret.isNullOrBlank()

@Preview(showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun WorkspaceChannelListScreenPreview() {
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
            categories =
                listOf(
                    CategoryRecordDto("cat-core", "Core", 100L, false, "2026-12-28T00:00:00Z"),
                    CategoryRecordDto("cat-staff", "Stewards", 200L, false, "2026-12-28T00:00:00Z"),
                ),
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
                        topic = "Daily team coordination",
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
                    ChannelRecordDto(
                        rkey = "ch-announcements",
                        spaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/default",
                        channelMode = "mls",
                        conversationId = "convo-announcements",
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-core",
                        name = "announcements",
                        topic = "Release updates",
                        order = 200L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = ChannelPostPolicy.ADMINS_ONLY,
                        inviteLinkId = null,
                        inviteSecret = null,
                        inviteMode = null,
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = WorkspaceBindingStatus.Verified,
                    ),
                    ChannelRecordDto(
                        rkey = "ch-mods",
                        spaceUri = "at:space/did:plc:catbirdteam000000000001/blue.catbird.chat.channels/mods-private",
                        channelMode = "mls",
                        conversationId = "convo-mods",
                        sequencerDid = "did:web:chat.catbird.blue",
                        categoryRkey = "cat-staff",
                        name = "mods",
                        topic = "Role-gated moderation",
                        order = 100L,
                        historyPolicy = ChannelHistoryPolicy.SHARED,
                        rollingDays = null,
                        postPolicy = ChannelPostPolicy.MODERATORS_AND_ADMINS,
                        inviteLinkId = null,
                        inviteSecret = null,
                        inviteMode = "approvalRequired",
                        archived = false,
                        createdAt = "2026-12-28T00:00:00Z",
                        bindingStatus = WorkspaceBindingStatus.Verified,
                    ),
                ),
        )

    CatbirdTheme(dynamicColor = false) {
        WorkspaceChannelListScreen(
            workspace = sampleWorkspace,
            unenabledGroup = null,
            sessionState = WorkspaceSessionState.Personal("did:plc:alice", "alice.bsky.social"),
            collapsedCategoryRkeys = emptySet(),
            unreadCountByConversationId = mapOf("convo-announcements" to 2),
            joinedConversationIds = setOf("convo-general", "convo-announcements", "convo-mods"),
            selectedConversationId = "convo-general",
            hostErrorMessage = null,
            isRefreshing = false,
            isEnablingChannels = false,
            onRefresh = {},
            onToggleCategory = {},
            onChannelClick = { _, _ -> },
            onOpenSettings = {},
            onEnableChannelsForGroup = {},
        )
    }
}
