package blue.catbird.feature.chat.workspaces

import blue.catbird.data.auth.SessionData
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.CreateWorkspaceInput
import blue.catbird.mls.MemberRole
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.MlsSessionRouting
import blue.catbird.mls.MlsWorkspaceBridge
import blue.catbird.mls.WorkspaceBindingStatus
import blue.catbird.mls.WorkspaceHostTarget
import blue.catbird.mls.WorkspaceSummary

internal fun reduceWorkspaceList(
    current: WorkspaceUiState,
    workspaces: List<WorkspaceSummary>,
): WorkspaceUiState {
    val defaultCollapsed =
        workspaces
            .flatMap { ws -> ws.categories }
            .filter { it.collapsedByDefault }
            .mapTo(HashSet()) { it.rkey }
    val nextCollapsed =
        if (current.collapsedCategoryRkeys.isEmpty()) defaultCollapsed else current.collapsedCategoryRkeys
    val nextDestination =
        when (val dest = current.selectedDestination) {
            WorkspaceDestination.DirectMessages ->
                current.sessionState.activeGroupDid
                    ?.let { WorkspaceDestination.Workspace(it) }
                    ?: dest
            is WorkspaceDestination.Workspace -> dest
        }
    return current.copy(
        workspaces = workspaces,
        collapsedCategoryRkeys = nextCollapsed,
        selectedDestination = nextDestination,
    )
}

internal fun resolveWorkspaceSessionState(
    session: SessionData?,
    accounts: Map<String, Pair<String?, String?>>,
    hasStoredAccount: (String) -> Boolean,
): WorkspaceSessionState {
    if (session == null) return WorkspaceSessionState.Personal(actorDid = "")
    val routing =
        runCatching {
            MlsWorkspaceBridge.resolveSessionRouting(
                sessionDid = session.did,
                approvingMemberDid = session.approvingMemberDid,
            )
        }.getOrElse {
            MlsSessionRouting.PersonalAccount(actorDid = session.did)
        }
    return when (routing) {
        is MlsSessionRouting.PersonalAccount ->
            WorkspaceSessionState.Personal(
                actorDid = routing.actorDid,
                handle = session.handle,
            )
        is MlsSessionRouting.RouteToApprovingMember -> {
            val memberHandle = accounts[routing.memberDid]?.first
            if (hasStoredAccount(routing.memberDid)) {
                WorkspaceSessionState.ActingAsGroupRouted(
                    groupDid = routing.groupDid,
                    groupHandle = session.handle,
                    memberDid = routing.memberDid,
                    memberHandle = memberHandle,
                )
            } else {
                WorkspaceSessionState.ActingAsGroupMemberSignInRequired(
                    groupDid = routing.groupDid,
                    groupHandle = session.handle,
                    memberDid = routing.memberDid,
                    memberHandle = memberHandle,
                )
            }
        }
    }
}

internal fun resolveCreateWorkspaceHostTarget(form: CreateWorkspaceForm): WorkspaceHostTarget =
    if (form.useCatbirdHost) {
        WorkspaceHostTarget(
            hostOrigin = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_ORIGIN,
            hostDid = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_DID,
        )
    } else {
        MlsWorkspaceBridge.resolveGroupHostTarget(
            rawOrigin = form.customHostOrigin,
            optionalHostDid = form.customHostDid,
        )
    }

internal fun buildCreateWorkspaceInput(
    form: CreateWorkspaceForm,
    cleanName: String,
    cleanHandle: String,
    target: WorkspaceHostTarget,
    defaultSequencerDid: String,
): CreateWorkspaceInput =
    CreateWorkspaceInput(
        hostOrigin = target.hostOrigin,
        hostDid = target.hostDid,
        handle = cleanHandle,
        displayName = cleanName,
        description = form.description?.trim()?.takeIf { it.isNotEmpty() },
        joinPolicy = form.joinPolicy,
        metaPublicRead = false,
        stewards = emptyList(),
        admissionToken = null,
        defaultSequencerDid = defaultSequencerDid,
        archiveIndexerDid = null,
        defaultHistoryVisibility = form.defaultHistoryVisibility,
    )

internal fun isWorkspaceInviteLinkInput(cleaned: String): Boolean =
    cleaned.contains("/join#") ||
        cleaned.startsWith("blue.catbird://join#") ||
        cleaned.startsWith("v1:")

internal fun findWorkspaceByHandleOrDid(
    workspaces: List<WorkspaceSummary>,
    cleanedQuery: String,
): WorkspaceSummary? {
    val normalizedQuery = cleanedQuery.removePrefix("@").lowercase()
    return workspaces.firstOrNull { ws ->
        ws.handle.removePrefix("@").equals(normalizedQuery, ignoreCase = true) ||
            MlsSdkManager.canonicalDidEquals(ws.groupDid, cleanedQuery)
    }
}

private data class ActingAsSessionHandles(
    val groupHandle: String?,
    val memberHandle: String?,
    val signInRequiredMember: String?,
)

private fun resolveActingAsHandles(
    session: WorkspaceSessionState,
    fallbackGroupHandle: String,
): ActingAsSessionHandles =
    when (session) {
        is WorkspaceSessionState.ActingAsGroupRouted ->
            ActingAsSessionHandles(
                groupHandle = session.groupHandle ?: fallbackGroupHandle,
                memberHandle = session.memberHandle ?: session.memberDid,
                signInRequiredMember = null,
            )
        is WorkspaceSessionState.ActingAsGroupMemberSignInRequired ->
            ActingAsSessionHandles(
                groupHandle = session.groupHandle ?: fallbackGroupHandle,
                memberHandle = session.memberHandle ?: session.memberDid,
                signInRequiredMember = session.memberHandle ?: session.memberDid,
            )
        is WorkspaceSessionState.Personal ->
            ActingAsSessionHandles(
                groupHandle = null,
                memberHandle = null,
                signInRequiredMember = null,
            )
    }

internal fun shouldAutoInspectChannelDrift(
    state: WorkspaceUiState,
    workspace: WorkspaceSummary,
    channel: ChannelRecordDto,
    isMlsInitialized: Boolean,
): Boolean {
    val canManageRoster =
        workspace.viewerMlsRole == MemberRole.ADMIN || workspace.viewerMlsRole == MemberRole.MODERATOR
    val isVerified = channel.bindingStatus is WorkspaceBindingStatus.Verified
    return isMlsInitialized &&
        canManageRoster &&
        isVerified &&
        state.sessionState !is WorkspaceSessionState.ActingAsGroupMemberSignInRequired &&
        channel.conversationId !in state.reconcilingConversationIds
}

internal fun buildChannelTranscriptContext(
    state: WorkspaceUiState,
    conversationId: String,
): ChannelTranscriptContext? {
    val matchedWorkspace =
        state.workspaces.firstOrNull { ws ->
            ws.channels.any { it.conversationId == conversationId }
        } ?: return null
    val channel = matchedWorkspace.channels.first { it.conversationId == conversationId }
    val drift = state.driftReportsByConversationId[conversationId]
    val effectiveBindingStatus = drift?.bindingStatus ?: channel.bindingStatus
    val hostError =
        state.hostErrorByGroupDid[matchedWorkspace.groupDid]
            ?: (effectiveBindingStatus as? WorkspaceBindingStatus.HostUnreachable)?.reason
    val acting = resolveActingAsHandles(state.sessionState, matchedWorkspace.handle)
    val rosterState = state.scaling.rosterByConversationId[conversationId]
    val effectiveMemberCount = rosterState?.memberCount?.takeIf { it > 0 } ?: matchedWorkspace.memberCount.toInt()
    val effectiveLeafCount = rosterState?.leafCount?.takeIf { it > 0 }
    val recordVisibility = MlsChannelArchiveBridge.fromChannelRecord(channel)
    val archiveState =
        state.archiveAndOd1c.archiveByConversationId[conversationId]
            ?: ChannelArchiveScrollbackState(
                conversationId = conversationId,
                historyVisibility = recordVisibility,
            )
    val effectiveVisibility =
        archiveState.historyVisibility ?: archiveState.eraState?.historyVisibility ?: recordVisibility

    return ChannelTranscriptContext(
        conversationId = conversationId,
        workspaceGroupDid = matchedWorkspace.groupDid,
        workspaceHandle = matchedWorkspace.handle,
        workspaceDisplayName = matchedWorkspace.displayName,
        hostOrigin = matchedWorkspace.hostOrigin,
        hostDid = matchedWorkspace.hostDid,
        channelName = channel.name,
        channelTopic = channel.topic,
        channelSpaceUri = channel.spaceUri,
        channelRkey = channel.rkey,
        postPolicy = channel.postPolicy,
        viewerMlsRole = matchedWorkspace.viewerMlsRole,
        bindingStatus = effectiveBindingStatus,
        archived = channel.archived,
        driftReport = drift,
        isReconcilingDrift = conversationId in state.reconcilingConversationIds,
        hostUnreachableReason = hostError,
        actingAsGroupHandle = acting.groupHandle,
        actingAsMemberHandle = acting.memberHandle,
        requiresApprovingMemberSignIn = acting.signInRequiredMember,
        channelMemberCount = effectiveMemberCount,
        channelLeafCount = effectiveLeafCount,
        d1Progress = state.scaling.d1ProgressByConversationId[conversationId],
        d1QuarantinedEntries = state.scaling.d1QuarantinedByConversationId[conversationId].orEmpty(),
        isAdvancingD1 = conversationId in state.scaling.advancingD1ConversationIds,
        notificationMode = state.scaling.notificationModeByConversationId[conversationId],
        isUpdatingNotificationMode = conversationId in state.scaling.updatingNotificationModeIds,
        eraState = archiveState.eraState,
        historyVisibility = effectiveVisibility,
        scrollbackState = archiveState,
        authOutageState = state.archiveAndOd1c.authOutageByConversationId[conversationId],
        od1cEnabled = state.archiveAndOd1c.od1cEnforcementEnabled,
        spacesUnsupportedError = state.archiveAndOd1c.spacesUnsupportedError,
    )
}
