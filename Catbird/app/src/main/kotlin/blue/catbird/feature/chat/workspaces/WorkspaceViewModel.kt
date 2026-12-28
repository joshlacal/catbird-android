package blue.catbird.feature.chat.workspaces

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.IoDispatcher
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.EnableChannelsInput
import blue.catbird.mls.JoinChannelInput
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.UpdateChannelCategoryInput
import blue.catbird.mls.WorkspaceJoinOutcome
import blue.catbird.mls.WorkspaceSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * ViewModel owning Atmosphere Groups Workspaces & MLS `#channels` state (`Spec §4.1`, `§4.2`, `§9.2`).
 *
 * Strictly honors `ctl #2`: when the signed-in user has NOT opted into Workspaces, has 0
 * chat-enabled workspaces, and is not in an active `"Acting as @group via @member"` session,
 * this ViewModel keeps the left rail hidden and performs ZERO `group-host`, Spaces, or `mls-ds`
 * workspace calls.
 */
@Suppress("TooManyFunctions")
@HiltViewModel
class WorkspaceViewModel private constructor(
    private val mlsClient: MLSClient,
    private val mlsSdkManager: MlsSdkManager,
    private val sessionManager: SessionManager,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher,
    autoStartObservers: Boolean,
) : ViewModel() {
    @Inject
    constructor(
        mlsClient: MLSClient,
        mlsSdkManager: MlsSdkManager,
        sessionManager: SessionManager,
        settingsRepository: SettingsRepository,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ) : this(mlsClient, mlsSdkManager, sessionManager, settingsRepository, ioDispatcher, autoStartObservers = true)

    internal constructor(
        mlsClient: MLSClient,
        mlsSdkManager: MlsSdkManager,
        sessionManager: SessionManager,
        settingsRepository: SettingsRepository,
        ioDispatcher: CoroutineDispatcher,
        autoStartObservers: Boolean,
        @Suppress("UNUSED_PARAMETER") forTesting: Boolean = true,
    ) : this(mlsClient, mlsSdkManager, sessionManager, settingsRepository, ioDispatcher, autoStartObservers)

    private val _uiState = MutableStateFlow(initialUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    init {
        if (autoStartObservers) {
            bootstrapState()
        }
    }

    private fun initialUiState(): WorkspaceUiState {
        val optedIn = settingsRepository.workspacesOptedIn
        val sessionState = resolveCurrentSessionState()
        val initialDestination =
            sessionState.activeGroupDid?.let { WorkspaceDestination.Workspace(it) }
                ?: WorkspaceDestination.DirectMessages
        return WorkspaceUiState(isOptedIn = optedIn, selectedDestination = initialDestination, sessionState = sessionState)
    }

    private fun bootstrapState() {
        viewModelScope.launch {
            settingsRepository.observeWorkspacesOptedIn().collect { optedIn -> _uiState.update { it.copy(isOptedIn = optedIn) } }
        }
        viewModelScope.launch {
            mlsSdkManager.workspacesFlow.collect { workspaces -> _uiState.update { reduceWorkspaceList(it, workspaces) } }
        }
        viewModelScope.launch {
            mlsSdkManager.joinedGroupsWithoutChannelsFlow.collect { groups ->
                _uiState.update { it.copy(joinedGroupsWithoutChannels = groups) }
            }
        }
        viewModelScope.launch {
            mlsSdkManager.conversationsFlow.collect { conversations ->
                val unreadMap = conversations.associate { it.conversationID to it.unreadCount }
                val joinedIds = conversations.mapTo(HashSet()) { it.conversationID }
                _uiState.update { it.copy(unreadCountByConversationId = unreadMap, joinedConversationIds = joinedIds) }
            }
        }
        refreshSessionIdentity()
        // `ctl #2`: zero workspace network calls when not opted-in, 0 workspaces, and personal session.
        if (_uiState.value.shouldShowWorkspaceRail &&
            _uiState.value.sessionState !is WorkspaceSessionState.ActingAsGroupMemberSignInRequired
        ) {
            refreshWorkspaces(force = false)
        }
    }

    /** Re-evaluates active OAuth session (`Session.member`) and updates group-session routing (`Spec §9.2`). */
    fun refreshSessionIdentity() {
        val nextSessionState = resolveCurrentSessionState()
        _uiState.update { current ->
            val nextDest =
                when (nextSessionState) {
                    is WorkspaceSessionState.ActingAsGroupRouted -> WorkspaceDestination.Workspace(nextSessionState.groupDid)
                    is WorkspaceSessionState.ActingAsGroupMemberSignInRequired -> WorkspaceDestination.Workspace(nextSessionState.groupDid)
                    is WorkspaceSessionState.Personal -> current.selectedDestination
                }
            current.copy(sessionState = nextSessionState, selectedDestination = nextDest)
        }
    }

    private fun resolveCurrentSessionState(): WorkspaceSessionState =
        resolveWorkspaceSessionState(
            session = sessionManager.getSession(),
            accounts = sessionManager.getAccountsMetadata(),
            hasStoredAccount = sessionManager::hasStoredAccount,
        )

    /** 1-tap opt-in from the DM top-bar Workspaces/`+` button: reveals the rail and opens the `+` sheet. */
    fun optInAndOpenSheet(initialTab: CreateJoinWorkspaceTab = CreateJoinWorkspaceTab.CREATE) {
        if (!_uiState.value.isOptedIn) {
            settingsRepository.workspacesOptedIn = true
        }
        _uiState.update {
            it.copy(isOptedIn = true, showCreateJoinSheet = true, activeCreateJoinTab = initialTab, errorMessage = null)
        }
        if (mlsClient.isInitialized) {
            refreshWorkspaces(force = true)
        }
    }

    fun openCreateJoinSheet(tab: CreateJoinWorkspaceTab = CreateJoinWorkspaceTab.CREATE) {
        _uiState.update { it.copy(showCreateJoinSheet = true, activeCreateJoinTab = tab, errorMessage = null) }
        if (tab == CreateJoinWorkspaceTab.YOUR_GROUPS && mlsClient.isInitialized) {
            discoverExternalGroups()
        }
    }

    fun selectCreateJoinTab(tab: CreateJoinWorkspaceTab) {
        _uiState.update { it.copy(activeCreateJoinTab = tab, errorMessage = null) }
        if (tab == CreateJoinWorkspaceTab.YOUR_GROUPS && mlsClient.isInitialized) {
            discoverExternalGroups()
        }
    }

    fun dismissCreateJoinSheet() {
        _uiState.update { it.copy(showCreateJoinSheet = false, errorMessage = null) }
    }

    fun openWorkspaceSettingsSheet() {
        _uiState.update { it.copy(showWorkspaceSettingsSheet = true, errorMessage = null) }
    }

    fun dismissWorkspaceSettingsSheet() {
        _uiState.update { it.copy(showWorkspaceSettingsSheet = false, errorMessage = null) }
    }

    fun selectDirectMessages() {
        _uiState.update { it.copy(selectedDestination = WorkspaceDestination.DirectMessages) }
    }

    fun selectWorkspace(groupDid: String) {
        val canonical = MlsSdkManager.normalizeAccountDid(groupDid)
        _uiState.update { it.copy(selectedDestination = WorkspaceDestination.Workspace(canonical)) }
    }

    fun toggleCategoryCollapsed(categoryRkey: String) {
        _uiState.update { current ->
            val updated =
                if (categoryRkey in current.collapsedCategoryRkeys) {
                    current.collapsedCategoryRkeys - categoryRkey
                } else {
                    current.collapsedCategoryRkeys + categoryRkey
                }
            current.copy(collapsedCategoryRkeys = updated)
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun canRunWorkspaceNetworkCall(force: Boolean = false): Boolean {
        val snapshot = _uiState.value
        return (force || snapshot.shouldShowWorkspaceRail) &&
            snapshot.sessionState !is WorkspaceSessionState.ActingAsGroupMemberSignInRequired &&
            mlsClient.isInitialized
    }

    /**
     * Refreshes workspaces and partitioned external groups.
     * Enforces `ctl #2`: returns immediately without network calls if the user has not opted in
     * and has 0 workspaces and is not in an active `@group` session (unless [force] is `true`).
     */
    fun refreshWorkspaces(force: Boolean = false) {
        if (!canRunWorkspaceNetworkCall(force)) return
        launchWorkspaceIo(
            onStart = { it.copy(isLoadingWorkspaces = true, isDiscoveringExternalGroups = true) },
            onError = { e ->
                Timber.w(e, "Workspace discovery failed")
                val activeGroup = (_uiState.value.selectedDestination as? WorkspaceDestination.Workspace)?.groupDid
                _uiState.update { current ->
                    val nextHostErrors =
                        if (activeGroup != null) {
                            current.hostErrorByGroupDid + (activeGroup to mapWorkspaceError(e, "Host unreachable"))
                        } else {
                            current.hostErrorByGroupDid
                        }
                    current.copy(hostErrorByGroupDid = nextHostErrors, isLoadingWorkspaces = false, isDiscoveringExternalGroups = false)
                }
            },
        ) {
            val discovered = mlsClient.discoverJoinedGroupsPartitioned()
            _uiState.update { current ->
                reduceWorkspaceList(current, discovered.workspaces).copy(
                    joinedGroupsWithoutChannels = discovered.withoutChannels,
                    hostErrorByGroupDid = emptyMap(),
                    isLoadingWorkspaces = false,
                    isDiscoveringExternalGroups = false,
                )
            }
        }
    }

    fun discoverExternalGroups() {
        if (!canRunWorkspaceNetworkCall()) return
        launchWorkspaceIo(
            onStart = { it.copy(isDiscoveringExternalGroups = true) },
            onError = { e ->
                Timber.w(e, "Failed to list joined groups without channels")
                _uiState.update {
                    it.copy(
                        isDiscoveringExternalGroups = false,
                        errorMessage = mapWorkspaceError(e, "Couldn't load your Atmosphere Groups."),
                    )
                }
            },
        ) {
            val groups = mlsClient.listJoinedGroupsWithoutChannels()
            _uiState.update { it.copy(joinedGroupsWithoutChannels = groups, isDiscoveringExternalGroups = false) }
        }
    }

    /**
     * Creates a new Workspace on `groups.catbird.blue` (requesting an Option 5A admission JWT
     * automatically via `nest`) or on a custom BYO `group-host`.
     */
    fun createWorkspace(
        form: CreateWorkspaceForm,
        onCreated: ((WorkspaceSummary) -> Unit)? = null,
    ) {
        val validationError = validateCreateWorkspaceForm(form)
        if (validationError != null) {
            _uiState.update { it.copy(errorMessage = validationError) }
            return
        }
        val target =
            runCatching { resolveCreateWorkspaceHostTarget(form) }.getOrElse { err ->
                Timber.w(err, "Invalid custom workspace host target")
                _uiState.update { it.copy(errorMessage = "Enter a valid public HTTPS workspace host URL.") }
                return
            }
        val input =
            buildCreateWorkspaceInput(form, form.displayName.trim(), form.handle.trim(), target, mlsSdkManager.currentHomeDsDid())
        launchWorkspaceIo(
            onStart = { it.copy(isCreatingWorkspace = true, errorMessage = null) },
            onError = { e ->
                Timber.e(e, "Failed to create workspace")
                _uiState.update {
                    it.copy(isCreatingWorkspace = false, errorMessage = mapWorkspaceError(e, "Couldn't create workspace."))
                }
            },
        ) {
            val created = mlsClient.createWorkspace(input = input, autoRequestAdmission = form.useCatbirdHost)
            settingsRepository.workspacesOptedIn = true
            _uiState.update { reduceCreatedWorkspace(it, created) }
            onCreated?.invoke(created)
        }
    }

    private fun validateCreateWorkspaceForm(form: CreateWorkspaceForm): String? =
        when {
            _uiState.value.sessionState is WorkspaceSessionState.ActingAsGroupMemberSignInRequired ->
                "Sign in with your personal member account first."
            form.displayName.trim().isEmpty() || form.handle.trim().isEmpty() ->
                "Enter a workspace name and handle."
            else -> null
        }

    /** Enables encrypted channels on an existing joined Atmosphere Group (1-tap for admins). */
    fun enableChannelsForGroup(
        group: JoinedGroupWithoutChannels,
        onEnabled: ((WorkspaceSummary) -> Unit)? = null,
    ) {
        if (!group.viewerIsAdmin) {
            _uiState.update { it.copy(snackbarMessage = "Ask an admin of ${group.displayName} to enable channels.") }
            return
        }
        launchWorkspaceIo(
            onStart = { it.copy(enablingChannelsGroupDid = group.groupDid, errorMessage = null) },
            onError = { e ->
                Timber.e(e, "Failed to enable channels for %s", group.groupDid)
                _uiState.update {
                    it.copy(
                        enablingChannelsGroupDid = null,
                        errorMessage = mapWorkspaceError(e, "Couldn't enable channels for ${group.displayName}."),
                    )
                }
            },
        ) {
            val enabled =
                mlsClient.enableChannelsForGroup(
                    EnableChannelsInput(
                        groupDid = group.groupDid,
                        hostOrigin = group.hostOrigin,
                        hostDid = group.hostDid,
                        defaultSequencerDid = mlsSdkManager.currentHomeDsDid(),
                        archiveIndexerDid = null,
                        defaultHistoryVisibility = null,
                    ),
                )
            settingsRepository.workspacesOptedIn = true
            _uiState.update { reduceEnabledWorkspace(it, enabled) }
            onEnabled?.invoke(enabled)
        }
    }

    /** Joins a workspace via invite link or refreshes discovery to locate a workspace by handle/DID. */
    fun joinWorkspaceOrInvite(
        rawInput: String,
        onJoinedConversation: ((String) -> Unit)? = null,
    ) {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a workspace handle, DID, or invite link.") }
            return
        }
        launchWorkspaceIo(
            onStart = { it.copy(isJoiningWorkspace = true, errorMessage = null) },
            onError = { e ->
                Timber.e(e, "Failed to join workspace %s", cleaned)
                _uiState.update {
                    it.copy(isJoiningWorkspace = false, errorMessage = mapWorkspaceError(e, "Couldn't join workspace."))
                }
            },
        ) {
            if (isWorkspaceInviteLinkInput(cleaned)) {
                redeemWorkspaceInviteLink(cleaned, onJoinedConversation)
            } else {
                lookupJoinedWorkspaceByQuery(cleaned)
            }
        }
    }

    private fun redeemWorkspaceInviteLink(
        cleanedLink: String,
        onJoinedConversation: ((String) -> Unit)?,
    ) {
        val outcome = mlsSdkManager.joinViaInviteLink(cleanedLink)
        settingsRepository.workspacesOptedIn = true
        _uiState.update {
            it.copy(isOptedIn = true, isJoiningWorkspace = false, showCreateJoinSheet = false, snackbarMessage = "Joined channel")
        }
        onJoinedConversation?.invoke(outcome.conversationId)
        refreshWorkspaces(force = true)
    }

    private suspend fun lookupJoinedWorkspaceByQuery(cleanedQuery: String) {
        val initial = mlsClient.discoverJoinedGroupsPartitioned()
        val alreadyJoined = findWorkspaceByHandleOrDid(initial.workspaces, cleanedQuery)
        if (alreadyJoined != null) {
            settingsRepository.workspacesOptedIn = true
            _uiState.update { reduceJoinedWorkspaceResult(it, initial.workspaces, initial.withoutChannels, alreadyJoined) }
            return
        }
        when (val joinOutcome = mlsClient.requestJoinWorkspace(cleanedQuery)) {
            is WorkspaceJoinOutcome.ApprovalPending -> {
                settingsRepository.workspacesOptedIn = true
                _uiState.update {
                    it.copy(
                        isOptedIn = true,
                        isJoiningWorkspace = false,
                        showCreateJoinSheet = false,
                        snackbarMessage = "Join request sent — waiting for admin approval",
                    )
                }
            }
            is WorkspaceJoinOutcome.Joined -> {
                val refreshed = mlsClient.discoverJoinedGroupsPartitioned()
                val matched =
                    findWorkspaceByHandleOrDid(refreshed.workspaces, joinOutcome.groupDid)
                        ?: findWorkspaceByHandleOrDid(refreshed.workspaces, cleanedQuery)
                settingsRepository.workspacesOptedIn = true
                _uiState.update { reduceJoinedWorkspaceResult(it, refreshed.workspaces, refreshed.withoutChannels, matched) }
            }
        }
    }

    /** Joins an unjoined `#channel` inside a workspace via its Space invite access and opens it. */
    fun openOrJoinChannel(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
        onOpenConversation: (String) -> Unit,
    ) {
        val linkId = channel.inviteLinkId
        val secret = channel.inviteSecret
        if (channel.conversationId in _uiState.value.joinedConversationIds || linkId.isNullOrBlank() || secret.isNullOrBlank()) {
            onOpenConversation(channel.conversationId)
            maybeAutoInspectChannelDrift(workspace, channel)
            return
        }
        launchChannelMutation("Couldn't join #${channel.name}.") {
            mlsClient.joinChannel(
                JoinChannelInput(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    channelSpaceUri = channel.spaceUri,
                    channelRkey = channel.rkey,
                    conversationId = channel.conversationId,
                    sequencerDid = channel.sequencerDid,
                    inviteLinkId = linkId,
                    inviteSecret = secret,
                ),
            )
            _uiState.update { current ->
                current.copy(isMutatingChannel = false, joinedConversationIds = current.joinedConversationIds + channel.conversationId)
            }
            onOpenConversation(channel.conversationId)
            maybeAutoInspectChannelDrift(workspace, channel)
        }
    }

    /** Auto-checks `GroupRosterReconciler` drift when an Admin/Moderator opens a verified joined `#channel`. */
    fun onChannelOpened(conversationId: String) {
        val pair = findWorkspaceAndChannel(conversationId) ?: return
        val state = _uiState.value
        if (conversationId in state.joinedConversationIds && conversationId !in state.driftReportsByConversationId) {
            maybeAutoInspectChannelDrift(pair.first, pair.second)
        }
    }

    private fun maybeAutoInspectChannelDrift(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        if (shouldAutoInspectChannelDrift(_uiState.value, workspace, channel, mlsClient.isInitialized)) {
            inspectChannelDrift(workspace, channel)
        }
    }

    fun createCategory(
        workspace: WorkspaceSummary,
        name: String,
    ) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        val nextOrder = (workspace.categories.maxOfOrNull { it.order } ?: 0L) + 100L
        launchChannelMutation("Couldn't create category.") {
            val created =
                mlsClient.createCategory(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    name = cleaned,
                    order = nextOrder,
                    collapsedByDefault = false,
                )
            _uiState.update { reduceCreatedCategory(it, workspace.groupDid, created) }
        }
    }

    fun createChannel(
        workspace: WorkspaceSummary,
        form: CreateChannelForm,
        onCreated: ((ChannelRecordDto) -> Unit)? = null,
    ) {
        val cleanName = normalizeChannelName(form.name)
        if (cleanName.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a channel name.") }
            return
        }
        val input = buildCreateChannelInput(workspace, form, cleanName)
        launchChannelMutation("Couldn't create #$cleanName.") {
            val created = mlsClient.createChannel(input)
            _uiState.update { reduceCreatedChannel(it, workspace.groupDid, created) }
            onCreated?.invoke(created)
        }
    }

    fun updateChannelCategory(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
        categoryRkey: String?,
        order: Long? = null,
    ) {
        launchChannelMutation("Couldn't update channel category.") {
            val updated =
                mlsClient.updateChannelCategory(
                    UpdateChannelCategoryInput(
                        groupDid = workspace.groupDid,
                        hostOrigin = workspace.hostOrigin,
                        hostDid = workspace.hostDid,
                        channelSpaceUri = channel.spaceUri,
                        channelRkey = channel.rkey,
                        categoryRkey = categoryRkey,
                        order = order,
                    ),
                )
            _uiState.update { reduceUpdatedChannel(it, workspace.groupDid, updated) }
        }
    }

    fun inspectChannelDrift(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        launchWorkspaceIo(
            onError = { e ->
                Timber.w(e, "Failed to inspect channel drift for %s", channel.conversationId)
                _uiState.update { current ->
                    current.copy(
                        hostErrorByGroupDid =
                            current.hostErrorByGroupDid + (workspace.groupDid to mapWorkspaceError(e, "Host unreachable")),
                    )
                }
            },
        ) {
            val report =
                mlsClient.inspectWorkspaceChannelDrift(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    channelSpaceUri = channel.spaceUri,
                    channelRkey = channel.rkey,
                    conversationId = channel.conversationId,
                )
            _uiState.update { current ->
                current.copy(driftReportsByConversationId = current.driftReportsByConversationId + (channel.conversationId to report))
            }
        }
    }

    fun reconcileChannel(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        launchWorkspaceIo(
            onStart = { it.copy(reconcilingConversationIds = it.reconcilingConversationIds + channel.conversationId) },
            onError = { e ->
                Timber.e(e, "Failed to reconcile channel %s", channel.conversationId)
                _uiState.update { current ->
                    current.copy(
                        reconcilingConversationIds = current.reconcilingConversationIds - channel.conversationId,
                        errorMessage = mapWorkspaceError(e, "Couldn't sync roster for #${channel.name}."),
                    )
                }
            },
        ) {
            val outcome =
                mlsClient.reconcileWorkspaceChannel(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    channelSpaceUri = channel.spaceUri,
                    channelRkey = channel.rkey,
                    conversationId = channel.conversationId,
                )
            _uiState.update { current ->
                current.copy(
                    driftReportsByConversationId = current.driftReportsByConversationId - channel.conversationId,
                    reconcilingConversationIds = current.reconcilingConversationIds - channel.conversationId,
                    snackbarMessage =
                        "Synced #${channel.name}: removed ${outcome.removedDids.size}, updated ${outcome.updatedRoles.size} roles",
                )
            }
        }
    }

    fun reconcileEjection(
        workspace: WorkspaceSummary,
        ejectedDid: String,
        ejectedPriorRoles: List<String>? = null,
    ) {
        launchChannelMutation("Couldn't complete ejection cleanup.") {
            val outcomes =
                mlsClient.reconcileWorkspaceEjection(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    ejectedDid = ejectedDid,
                    ejectedPriorRoles = ejectedPriorRoles,
                )
            _uiState.update { current ->
                current.copy(
                    isMutatingChannel = false,
                    snackbarMessage = "Rotated ${outcomes.size} workspace channels after ejection",
                )
            }
        }
    }

    /** Reconciles the channel matching [conversationId] directly from the transcript banner CTA. */
    fun reconcileChannelByConversationId(conversationId: String) {
        val pair = findWorkspaceAndChannel(conversationId) ?: return
        reconcileChannel(pair.first, pair.second)
    }

    /** Re-checks binding / host status for [conversationId] directly from the transcript banner CTA. */
    fun retryChannelHostSync(conversationId: String) {
        val pair = findWorkspaceAndChannel(conversationId) ?: return
        inspectChannelDrift(pair.first, pair.second)
    }

    /** Builds a [ChannelTranscriptContext] for [conversationId], or `null` for DMs / standalone groups. */
    fun observeChannelContext(conversationId: String): Flow<ChannelTranscriptContext?> =
        uiState.map { state -> buildChannelTranscriptContext(state, conversationId) }

    fun channelContextFor(conversationId: String): ChannelTranscriptContext? = buildChannelTranscriptContext(_uiState.value, conversationId)

    private fun findWorkspaceAndChannel(conversationId: String): Pair<WorkspaceSummary, ChannelRecordDto>? {
        for (ws in _uiState.value.workspaces) {
            val ch = ws.channels.firstOrNull { it.conversationId == conversationId }
            if (ch != null) return ws to ch
        }
        return null
    }

    private fun launchChannelMutation(
        fallbackError: String,
        block: suspend () -> Unit,
    ) {
        launchWorkspaceIo(
            onStart = { it.copy(isMutatingChannel = true, errorMessage = null) },
            onError = { e ->
                Timber.e(e, fallbackError)
                _uiState.update { it.copy(isMutatingChannel = false, errorMessage = mapWorkspaceError(e, fallbackError)) }
            },
            block = block,
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private fun launchWorkspaceIo(
        onStart: ((WorkspaceUiState) -> WorkspaceUiState)? = null,
        onError: (Exception) -> Unit,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch(ioDispatcher) {
            if (onStart != null) {
                _uiState.update(onStart)
            }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}
