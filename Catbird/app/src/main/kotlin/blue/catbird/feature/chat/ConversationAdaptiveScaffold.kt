package blue.catbird.feature.chat

import android.os.Parcelable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.chat.bluesky.BskyConversationScreen
import blue.catbird.feature.chat.workspaces.ChannelMemberDrawerSheet
import blue.catbird.feature.chat.workspaces.ChannelMemberDrawerState
import blue.catbird.feature.chat.workspaces.ChannelTranscriptContext
import blue.catbird.feature.chat.workspaces.CreateJoinWorkspaceSheet
import blue.catbird.feature.chat.workspaces.WorkspaceChannelListScreen
import blue.catbird.feature.chat.workspaces.WorkspaceDestination
import blue.catbird.feature.chat.workspaces.WorkspaceRail
import blue.catbird.feature.chat.workspaces.WorkspaceSessionState
import blue.catbird.feature.chat.workspaces.WorkspaceSettingsSheet
import blue.catbird.feature.chat.workspaces.WorkspaceUiState
import blue.catbird.feature.chat.workspaces.WorkspaceViewModel
import blue.catbird.feature.chat.workspaces.effectiveChannelNotificationMode
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.ui.adaptive.CatbirdListDetailScaffold
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.util.InAppBrowser
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize

@Parcelize
sealed interface SelectedConversation : Parcelable {
    @Parcelize
    data class Mls(
        val conversationId: String,
    ) : SelectedConversation

    @Parcelize
    data class Bluesky(
        val convoId: String,
    ) : SelectedConversation
}

/**
 * Responsive chat bubble max-width calculation:
 * Clamps chat bubbles to at most 80% of the containing detail pane width.
 */
fun calculateChatBubbleMaxWidth(paneWidth: Dp): Dp = paneWidth * 0.80f

/**
 * Adaptive scaffold for Chats & Atmosphere Groups Workspaces (`Spec §4.1`):
 * - **Phone Option A (single pane):** Auto-hides the 64dp left Workspace Rail until the user
 *   opts in, joins a workspace, or opens Chat under `"Acting as @group via @member"`. DM-only
 *   users keep 100% screen width and a compact top-bar Workspaces/`+` button. Once revealed,
 *   the 64dp rail sits beside the DM or `#channel` list, and tapping any DM or `#channel`
 *   navigates to a full-width transcript pane.
 * - **Tablet / Expanded width (dual pane):** Renders a 3-column layout (Workspace Rail +
 *   DM/Channel sidebar + Transcript detail pane) once Workspaces is active.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ConversationAdaptiveScaffold(
    onNavigateBack: () -> Unit = {},
    onNewConversation: () -> Unit = {},
    onRequestsClick: () -> Unit = {},
    onNavigateToProfile: ((String) -> Unit)? = null,
    onNavigateToThread: ((String) -> Unit)? = null,
    onNavigateToFeed: ((String) -> Unit)? = null,
    onNavigateToList: ((String) -> Unit)? = null,
    onNavigateToStarterPack: ((String) -> Unit)? = null,
    onGroupDetailClick: ((String) -> Unit)? = null,
    onOpenChatSettings: () -> Unit = {},
    onOpenLabyrinthSettings: () -> Unit = {},
    onOpenDeviceManagement: () -> Unit = onOpenLabyrinthSettings,
    onSignInApprovingMember: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    initialConversation: SelectedConversation? = null,
    workspaceViewModel: WorkspaceViewModel = hiltViewModel(),
) {
    val workspaceState by workspaceViewModel.uiState.collectAsStateWithLifecycle()
    val initialHistory =
        remember(initialConversation) {
            if (initialConversation != null) {
                listOf(
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List),
                    ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, initialConversation),
                )
            } else {
                listOf(ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List))
            }
        }

    val adaptiveInfo = currentWindowAdaptiveInfo()
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val navigator =
        rememberListDetailPaneScaffoldNavigator<SelectedConversation>(
            scaffoldDirective = directive,
            initialDestinationHistory = initialHistory,
        )
    val coroutineScope = rememberCoroutineScope()
    val isSinglePane = navigator.scaffoldDirective.maxHorizontalPartitions == 1
    val selectedConversation = navigator.currentDestination?.contentKey
    val selectedMlsId = (selectedConversation as? SelectedConversation.Mls)?.conversationId
    val openChannelContext: ChannelTranscriptContext? =
        remember(workspaceState, selectedMlsId) {
            selectedMlsId?.let(workspaceViewModel::channelContextFor)
        }

    LaunchedEffect(initialConversation) {
        if (initialConversation != null && navigator.currentDestination?.contentKey != initialConversation) {
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, initialConversation)
        }
    }

    LaunchedEffect(selectedMlsId) {
        selectedMlsId?.let(workspaceViewModel::onChannelOpened)
    }

    val openMlsConversation: (String) -> Unit = { id ->
        coroutineScope.launch {
            navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Mls(id))
        }
    }

    val dmUnreadTotal =
        remember(workspaceState.unreadCountByConversationId, workspaceState.workspaces) {
            computeDmUnreadTotal(workspaceState)
        }
    val actingGroupLabel = resolveActingGroupLabel(workspaceState.sessionState)

    val railSlot: @Composable () -> Unit = {
        WorkspaceRail(
            workspaces = workspaceState.workspaces,
            selectedDestination = workspaceState.selectedDestination,
            dmUnreadCount = dmUnreadTotal,
            workspaceUnreadCount = workspaceState::workspaceUnreadCount,
            onSelectDirectMessages = workspaceViewModel::selectDirectMessages,
            onSelectWorkspace = workspaceViewModel::selectWorkspace,
            onAddWorkspaceClick = { workspaceViewModel.openCreateJoinSheet() },
            actingAsUnlistedGroupDid = workspaceState.sessionState.activeGroupDid,
            actingAsGroupLabel = actingGroupLabel,
        )
    }

    val listContent: @Composable () -> Unit = {
        ConversationAdaptiveListContent(
            workspaceState = workspaceState,
            workspaceViewModel = workspaceViewModel,
            selectedConversation = selectedConversation,
            selectedMlsId = selectedMlsId,
            onConversationClick = openMlsConversation,
            onNewConversation = onNewConversation,
            onBlueskyConversationClick = { id ->
                coroutineScope.launch {
                    navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, SelectedConversation.Bluesky(id))
                }
            },
            onRequestsClick = onRequestsClick,
            onNavigateToProfile = onNavigateToProfile,
            onOpenChatSettings = onOpenChatSettings,
            onOpenLabyrinthSettings = onOpenLabyrinthSettings,
            onOpenDeviceManagement = onOpenDeviceManagement,
            onSignInApprovingMember = onSignInApprovingMember,
        )
    }

    val navigateBackFromDetail: () -> Unit = {
        coroutineScope.launch {
            if (navigator.canNavigateBack(BackNavigationBehavior.PopUntilContentChange)) {
                navigator.navigateBack(BackNavigationBehavior.PopUntilContentChange)
            } else if (isSinglePane) {
                onNavigateBack()
            }
        }
    }

    Row(modifier = modifier.fillMaxSize()) {
        // Expanded / Tablet 3-column layout: Workspace Rail anchors outside List-Detail panes.
        if (!isSinglePane) {
            AnimatedVisibility(
                visible = workspaceState.shouldShowWorkspaceRail,
                enter = CatbirdMotionTransitions.fadeInFast(),
                exit = CatbirdMotionTransitions.fadeOutFast(),
            ) {
                railSlot()
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            CatbirdListDetailScaffold(
                navigator = navigator,
                defaultBackBehavior = BackNavigationBehavior.PopUntilContentChange,
                modifier = Modifier.fillMaxSize(),
                listPane = {
                    AnimatedPane(modifier = Modifier.fillMaxSize()) {
                        ConversationWorkspaceListPane(
                            isSinglePane = isSinglePane,
                            showWorkspaceRail = workspaceState.shouldShowWorkspaceRail,
                            rail = railSlot,
                            content = listContent,
                        )
                    }
                },
                detailPane = { showDetailBackButton ->
                    AnimatedPane(modifier = Modifier.fillMaxSize()) {
                        ConversationAdaptiveDetailContent(
                            selectedConversation = selectedConversation,
                            showDetailBackButton = showDetailBackButton,
                            openChannelContext = openChannelContext,
                            workspaceViewModel = workspaceViewModel,
                            onBack = navigateBackFromDetail,
                            onGroupDetailClick = onGroupDetailClick,
                            onOpenMlsConversation = openMlsConversation,
                            onNavigateToProfile = onNavigateToProfile,
                            onNavigateToThread = onNavigateToThread,
                            onNavigateToFeed = onNavigateToFeed,
                            onNavigateToList = onNavigateToList,
                            onNavigateToStarterPack = onNavigateToStarterPack,
                            onSignInApprovingMember = onSignInApprovingMember,
                            onOpenDeviceManagement = onOpenDeviceManagement,
                        )
                    }
                },
            )
        }
    }

    ConversationAdaptiveWorkspaceSheets(
        workspaceState = workspaceState,
        workspaceViewModel = workspaceViewModel,
        openMlsConversation = openMlsConversation,
    )
}

private fun computeDmUnreadTotal(state: WorkspaceUiState): Int {
    val channelIds = state.workspaces.flatMapTo(HashSet()) { ws -> ws.channels.map { it.conversationId } }
    return state.unreadCountByConversationId
        .filterKeys { it !in channelIds }
        .values
        .sum()
}

private fun resolveActingGroupLabel(session: WorkspaceSessionState): String? =
    when (session) {
        is WorkspaceSessionState.ActingAsGroupRouted -> session.groupHandle ?: session.groupDid
        is WorkspaceSessionState.ActingAsGroupMemberSignInRequired -> session.groupHandle ?: session.groupDid
        is WorkspaceSessionState.Personal -> null
    }

@Composable
private fun ConversationAdaptiveListContent(
    workspaceState: WorkspaceUiState,
    workspaceViewModel: WorkspaceViewModel,
    selectedConversation: SelectedConversation?,
    selectedMlsId: String?,
    onConversationClick: (String) -> Unit,
    onNewConversation: () -> Unit,
    onBlueskyConversationClick: (String) -> Unit,
    onRequestsClick: () -> Unit,
    onNavigateToProfile: ((String) -> Unit)?,
    onOpenChatSettings: () -> Unit,
    onOpenLabyrinthSettings: () -> Unit,
    onOpenDeviceManagement: () -> Unit,
    onSignInApprovingMember: ((String) -> Unit)?,
) {
    when (workspaceState.selectedDestination) {
        WorkspaceDestination.DirectMessages ->
            ConversationListScreen(
                onConversationClick = onConversationClick,
                onNewConversation = onNewConversation,
                onBlueskyConversationClick = onBlueskyConversationClick,
                onRequestsClick = onRequestsClick,
                onNavigateToProfile = onNavigateToProfile,
                onOpenChatSettings = onOpenChatSettings,
                onOpenLabyrinthSettings = onOpenLabyrinthSettings,
                onOpenDeviceManagement = onOpenDeviceManagement,
                selectedConversation = selectedConversation,
                showWorkspacesOptInAction = !workspaceState.shouldShowWorkspaceRail,
                onOpenWorkspaces = { workspaceViewModel.optInAndOpenSheet() },
            )

        is WorkspaceDestination.Workspace -> {
            val activeWs = workspaceState.selectedWorkspace
            val hostError = activeWs?.let { workspaceState.hostErrorByGroupDid[it.groupDid] }
            WorkspaceChannelListScreen(
                workspace = activeWs,
                unenabledGroup = workspaceState.selectedUnenabledGroup,
                sessionState = workspaceState.sessionState,
                collapsedCategoryRkeys = workspaceState.collapsedCategoryRkeys,
                unreadCountByConversationId = workspaceState.unreadCountByConversationId,
                joinedConversationIds = workspaceState.joinedConversationIds,
                selectedConversationId = selectedMlsId,
                hostErrorMessage = hostError,
                isRefreshing = workspaceState.isLoadingWorkspaces,
                isEnablingChannels = workspaceState.enablingChannelsGroupDid != null,
                onRefresh = { workspaceViewModel.refreshWorkspaces(force = true) },
                onToggleCategory = workspaceViewModel::toggleCategoryCollapsed,
                onChannelClick = { ws, channel ->
                    workspaceViewModel.openOrJoinChannel(ws, channel, onConversationClick)
                },
                onOpenSettings = workspaceViewModel::openWorkspaceSettingsSheet,
                onEnableChannelsForGroup = { group -> workspaceViewModel.enableChannelsForGroup(group) },
                onSignInApprovingMember = onSignInApprovingMember,
                od1cEnforcementEnabled = workspaceState.archiveAndOd1c.od1cEnforcementEnabled,
                pendingJoinRequestConversationIds = workspaceState.archiveAndOd1c.pendingJoinRequestConversationIds,
                spacesUnsupportedError = workspaceState.archiveAndOd1c.spacesUnsupportedError,
            )
        }
    }
}

@Composable
private fun ConversationAdaptiveDetailContent(
    selectedConversation: SelectedConversation?,
    showDetailBackButton: Boolean,
    openChannelContext: ChannelTranscriptContext?,
    workspaceViewModel: WorkspaceViewModel,
    onBack: () -> Unit,
    onGroupDetailClick: ((String) -> Unit)?,
    onOpenMlsConversation: (String) -> Unit,
    onNavigateToProfile: ((String) -> Unit)?,
    onNavigateToThread: ((String) -> Unit)?,
    onNavigateToFeed: ((String) -> Unit)?,
    onNavigateToList: ((String) -> Unit)?,
    onNavigateToStarterPack: ((String) -> Unit)?,
    onSignInApprovingMember: ((String) -> Unit)?,
    onOpenDeviceManagement: () -> Unit,
) {
    when (selectedConversation) {
        is SelectedConversation.Mls -> {
            ConversationDetailScreen(
                conversationId = selectedConversation.conversationId,
                showBackButton = showDetailBackButton,
                onBack = onBack,
                onGroupDetailClick = { id -> onGroupDetailClick?.invoke(id) },
                onOpenDeviceManagement = onOpenDeviceManagement,
                onNavigateToThread = onNavigateToThread,
                onNavigateToProfile = onNavigateToProfile,
                onNavigateToConversation = onOpenMlsConversation,
                channelContext = openChannelContext,
                onRetryChannelHostSync = { workspaceViewModel.retryChannelHostSync(selectedConversation.conversationId) },
                onReconcileChannelDrift = {
                    workspaceViewModel.reconcileChannelByConversationId(selectedConversation.conversationId)
                },
                onOpenChannelMembers =
                    if (openChannelContext != null) {
                        { workspaceViewModel.openChannelMemberDrawer(selectedConversation.conversationId) }
                    } else {
                        null
                    },
                onSignInApprovingMember = onSignInApprovingMember,
                onLoadChannelScrollback =
                    if (openChannelContext != null) {
                        { workspaceViewModel.loadChannelScrollback(selectedConversation.conversationId) }
                    } else {
                        null
                    },
                onRequestChannelEraRoll =
                    if (openChannelContext != null) {
                        { workspaceViewModel.requestChannelEraRoll(selectedConversation.conversationId) }
                    } else {
                        null
                    },
                onRefreshChannelAuthOutage =
                    if (openChannelContext != null) {
                        { workspaceViewModel.refreshChannelAuthOutage(selectedConversation.conversationId) }
                    } else {
                        null
                    },
                onChannelSendersShown =
                    if (openChannelContext != null) {
                        workspaceViewModel::resolveChannelMemberNames
                    } else {
                        null
                    },
            )
        }

        is SelectedConversation.Bluesky -> {
            BskyConversationScreen(
                convoId = selectedConversation.convoId,
                showBackButton = showDetailBackButton,
                onBack = onBack,
                onNavigateToProfile = onNavigateToProfile,
                onNavigateToThread = onNavigateToThread,
                onNavigateToFeed = onNavigateToFeed,
                onNavigateToList = onNavigateToList,
                onNavigateToStarterPack = onNavigateToStarterPack,
            )
        }

        null -> ConversationDetailPlaceholder()
    }
}

@Composable
private fun ConversationAdaptiveWorkspaceSheets(
    workspaceState: WorkspaceUiState,
    workspaceViewModel: WorkspaceViewModel,
    openMlsConversation: (String) -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(workspaceState.permissionPageUrl) {
        val url = workspaceState.permissionPageUrl ?: return@LaunchedEffect
        workspaceViewModel.onPermissionPageOpened()
        InAppBrowser.openUrl(context, url, useInApp = true)
    }

    if (workspaceState.showCreateJoinSheet) {
        CreateJoinWorkspaceSheet(
            activeTab = workspaceState.activeCreateJoinTab,
            joinedGroupsWithoutChannels = workspaceState.joinedGroupsWithoutChannels,
            isCreatingWorkspace = workspaceState.isCreatingWorkspace,
            isDiscoveringExternalGroups = workspaceState.isDiscoveringExternalGroups,
            enablingChannelsGroupDid = workspaceState.enablingChannelsGroupDid,
            isJoiningWorkspace = workspaceState.isJoiningWorkspace,
            errorMessage = workspaceState.errorMessage,
            onSelectTab = workspaceViewModel::selectCreateJoinTab,
            onCreateWorkspace = { form -> workspaceViewModel.createWorkspace(form) },
            onEnableChannelsForGroup = { group -> workspaceViewModel.enableChannelsForGroup(group) },
            onRefreshExternalGroups = workspaceViewModel::discoverExternalGroups,
            onJoinWorkspace = { raw -> workspaceViewModel.joinWorkspaceOrInvite(raw, openMlsConversation) },
            onDismiss = workspaceViewModel::dismissCreateJoinSheet,
            needsPermissions = workspaceState.needsPermissions,
            isRequestingPermissions = workspaceState.isRequestingPermissions,
            onAllowAccess = workspaceViewModel::requestPermissions,
        )
    }

    val activeSettingsWorkspace = workspaceState.selectedWorkspace
    if (workspaceState.showWorkspaceSettingsSheet && activeSettingsWorkspace != null) {
        WorkspaceSettingsSheet(
            workspace = activeSettingsWorkspace,
            driftReportsByConversationId = workspaceState.driftReportsByConversationId,
            reconcilingConversationIds = workspaceState.reconcilingConversationIds,
            isMutating = workspaceState.isMutatingChannel,
            errorMessage = workspaceState.errorMessage,
            onCreateCategory = { name -> workspaceViewModel.createCategory(activeSettingsWorkspace, name) },
            onCreateChannel = { form -> workspaceViewModel.createChannel(activeSettingsWorkspace, form) },
            onUpdateChannelCategory = { channel, catRkey ->
                workspaceViewModel.updateChannelCategory(activeSettingsWorkspace, channel, catRkey)
            },
            onInspectChannelDrift = { channel ->
                workspaceViewModel.inspectChannelDrift(activeSettingsWorkspace, channel)
            },
            onReconcileChannel = { channel ->
                workspaceViewModel.reconcileChannel(activeSettingsWorkspace, channel)
            },
            onDismiss = workspaceViewModel::dismissWorkspaceSettingsSheet,
            od1cEnforcementEnabled = workspaceState.archiveAndOd1c.od1cEnforcementEnabled,
            isUpdatingOd1cEnforcement = workspaceState.archiveAndOd1c.isUpdatingOd1cEnforcement,
            bindingConversationIds = workspaceState.archiveAndOd1c.bindingConversationIds,
            strippingSecretConversationIds = workspaceState.archiveAndOd1c.strippingSecretConversationIds,
            onToggleOd1cEnforcement = workspaceViewModel::setOd1cEnforcementEnabled,
            onSetChannelWorkspaceBinding = { channel ->
                workspaceViewModel.setChannelWorkspaceBinding(activeSettingsWorkspace, channel)
            },
            onStripChannelInviteSecret = { channel ->
                workspaceViewModel.stripChannelInviteSecret(activeSettingsWorkspace, channel)
            },
        )
    }

    val activeDrawerConvoId = workspaceState.scaling.activeMemberDrawerConversationId
    if (activeDrawerConvoId != null) {
        val drawerContext = workspaceViewModel.channelContextFor(activeDrawerConvoId)
        val drawerRoster =
            workspaceState.scaling.rosterByConversationId[activeDrawerConvoId]
                ?: ChannelMemberDrawerState(
                    conversationId = activeDrawerConvoId,
                    memberCount = drawerContext?.channelMemberCount ?: 0,
                    leafCount = drawerContext?.channelLeafCount ?: 0,
                )
        LaunchedEffect(drawerRoster.participants) {
            workspaceViewModel.resolveChannelMemberNames(drawerRoster.participants.map { it.userDid })
        }
        val drawerNotificationMode =
            drawerContext?.effectiveNotificationMode
                ?: effectiveChannelNotificationMode(
                    explicitOrCached = workspaceState.scaling.notificationModeByConversationId[activeDrawerConvoId],
                    memberCount = drawerRoster.memberCount,
                )
        val drawerArchive = workspaceState.archiveAndOd1c.archiveByConversationId[activeDrawerConvoId]
        ChannelMemberDrawerSheet(
            channelName = drawerContext?.channelName ?: activeDrawerConvoId,
            canManageRoster = drawerContext?.canManageRoster == true,
            rosterState = drawerRoster,
            d1Progress = workspaceState.scaling.d1ProgressByConversationId[activeDrawerConvoId],
            d1QuarantinedEntries = workspaceState.scaling.d1QuarantinedByConversationId[activeDrawerConvoId].orEmpty(),
            isAdvancingD1 = activeDrawerConvoId in workspaceState.scaling.advancingD1ConversationIds,
            notificationMode = drawerNotificationMode,
            isUpdatingNotificationMode = activeDrawerConvoId in workspaceState.scaling.updatingNotificationModeIds,
            onRefreshRoster = { workspaceViewModel.refreshChannelRoster(activeDrawerConvoId) },
            onLoadMoreRoster = { workspaceViewModel.loadMoreChannelRoster(activeDrawerConvoId) },
            onAdvanceD1Verification = { workspaceViewModel.advanceChannelD1Verification(activeDrawerConvoId) },
            onSelectNotificationMode = { mode ->
                workspaceViewModel.setChannelNotificationMode(activeDrawerConvoId, mode)
            },
            onCleanupDormantLeaves = { workspaceViewModel.cleanupDormantChannelLeaves(activeDrawerConvoId) },
            onDismiss = workspaceViewModel::dismissChannelMemberDrawer,
            historyVisibility = drawerContext?.effectiveHistoryVisibility ?: blue.catbird.mls.ChannelHistoryVisibilityDto.Shared,
            isUpdatingHistoryVisibility = drawerArchive?.isUpdatingHistoryVisibility == true,
            eraState = drawerArchive?.eraState,
            isRollingEra = drawerArchive?.isRollingEra == true,
            isBindingChannel = activeDrawerConvoId in workspaceState.archiveAndOd1c.bindingConversationIds,
            onSelectHistoryVisibility = { visibility ->
                workspaceViewModel.setChannelHistoryVisibility(activeDrawerConvoId, visibility)
            },
            onRequestEraRoll = { workspaceViewModel.requestChannelEraRoll(activeDrawerConvoId) },
            onSetWorkspaceBinding = {
                workspaceViewModel.setChannelWorkspaceBindingByConversationId(activeDrawerConvoId)
            },
            memberNames = workspaceState.memberNamesByDid,
        )
    }
}

/**
 * Pure stateless Phone Option A / Tablet workspace-rail container extracted for deterministic
 * unit/Compose UI verification across compact and expanded widths.
 */
@Composable
internal fun ConversationWorkspaceListPane(
    isSinglePane: Boolean,
    showWorkspaceRail: Boolean,
    rail: @Composable () -> Unit,
    content: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxSize()) {
        if (isSinglePane && showWorkspaceRail) {
            rail()
        }
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            content()
        }
    }
}

/**
 * Pure stateless 3-column / Phone Option A workspace shell for Compose UI tests and previews.
 */
@Composable
internal fun WorkspaceAdaptiveLayoutShell(
    workspaceState: WorkspaceUiState,
    isExpandedWidth: Boolean,
    dmUnreadCount: Int,
    onSelectDirectMessages: () -> Unit,
    onSelectWorkspace: (String) -> Unit,
    onAddWorkspaceClick: () -> Unit,
    listContent: @Composable () -> Unit,
    detailContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val railSlot: @Composable () -> Unit = {
        WorkspaceRail(
            workspaces = workspaceState.workspaces,
            selectedDestination = workspaceState.selectedDestination,
            dmUnreadCount = dmUnreadCount,
            workspaceUnreadCount = workspaceState::workspaceUnreadCount,
            onSelectDirectMessages = onSelectDirectMessages,
            onSelectWorkspace = onSelectWorkspace,
            onAddWorkspaceClick = onAddWorkspaceClick,
            actingAsUnlistedGroupDid = workspaceState.sessionState.activeGroupDid,
        )
    }

    if (isExpandedWidth) {
        Row(modifier = modifier.fillMaxSize().testTag("workspace_three_column_layout")) {
            if (workspaceState.shouldShowWorkspaceRail) {
                railSlot()
            }
            Box(modifier = Modifier.weight(0.4f).fillMaxHeight().testTag("workspace_sidebar_column")) {
                listContent()
            }
            Box(modifier = Modifier.weight(0.6f).fillMaxHeight().testTag("workspace_detail_column")) {
                detailContent()
            }
        }
    } else {
        ConversationWorkspaceListPane(
            isSinglePane = true,
            showWorkspaceRail = workspaceState.shouldShowWorkspaceRail,
            rail = railSlot,
            content = listContent,
            modifier = modifier.testTag("workspace_phone_option_a_layout"),
        )
    }
}

@Composable
fun ConversationDetailPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .testTag("conversation_detail_placeholder"),
        contentAlignment = Alignment.Center,
    ) {
        CatbirdEmptyState(
            title = stringResource(R.string.chat_detail_placeholder_title),
            message = stringResource(R.string.chat_detail_placeholder_message),
            companionSlot = {
                CatbirdBirdCompanion(size = 64.dp, role = BirdRole.COMPANION, mood = BirdMood.NEUTRAL)
            },
        )
    }
}
