package blue.catbird.feature.chat.workspaces

import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.mls.CategoryRecordDto
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.CreateChannelInput
import blue.catbird.mls.JoinedGroupWithoutChannels
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.mls.MlsOd1cBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.WorkspaceAdmissionException
import blue.catbird.mls.WorkspaceSummary

internal fun normalizeChannelName(rawName: String): String =
    rawName
        .trim()
        .removePrefix("#")
        .lowercase()
        .replace(Regex("\\s+"), "-")

internal fun buildCreateChannelInput(
    workspace: WorkspaceSummary,
    form: CreateChannelForm,
    cleanName: String,
): CreateChannelInput {
    val nextOrder = (workspace.channels.maxOfOrNull { it.order } ?: 0L) + 100L
    val (resolvedHistoryPolicy, resolvedRollingDays) =
        MlsChannelArchiveBridge.toChannelHistoryPolicyPair(form.effectiveHistoryVisibility())
    return CreateChannelInput(
        groupDid = workspace.groupDid,
        hostOrigin = workspace.hostOrigin,
        hostDid = workspace.hostDid,
        channelSpaceUri = null,
        categoryRkey = form.categoryRkey,
        name = cleanName,
        topic = form.topic?.trim()?.takeIf { it.isNotEmpty() },
        order = nextOrder,
        historyPolicy = resolvedHistoryPolicy,
        rollingDays = resolvedRollingDays,
        postPolicy = form.postPolicy,
        unlisted = form.unlisted,
        allowedRoles = form.allowedRoles,
        approvalRequired = form.approvalRequired,
        sequencerDid = workspace.config.defaultSequencerDid,
    )
}

internal fun reduceCreatedWorkspace(
    current: WorkspaceUiState,
    created: WorkspaceSummary,
): WorkspaceUiState {
    val updated = current.workspaces.filterNot { MlsSdkManager.canonicalDidEquals(it.groupDid, created.groupDid) } + created
    return current.copy(
        isOptedIn = true,
        workspaces = updated,
        selectedDestination = WorkspaceDestination.Workspace(created.groupDid),
        isCreatingWorkspace = false,
        showCreateJoinSheet = false,
        snackbarMessage = "Workspace ${created.displayName} created",
    )
}

internal fun reduceEnabledWorkspace(
    current: WorkspaceUiState,
    enabled: WorkspaceSummary,
): WorkspaceUiState {
    val updatedWorkspaces =
        current.workspaces.filterNot { MlsSdkManager.canonicalDidEquals(it.groupDid, enabled.groupDid) } + enabled
    val remainingGroups =
        current.joinedGroupsWithoutChannels.filterNot { MlsSdkManager.canonicalDidEquals(it.groupDid, enabled.groupDid) }
    return current.copy(
        isOptedIn = true,
        workspaces = updatedWorkspaces,
        joinedGroupsWithoutChannels = remainingGroups,
        selectedDestination = WorkspaceDestination.Workspace(enabled.groupDid),
        enablingChannelsGroupDid = null,
        showCreateJoinSheet = false,
        snackbarMessage = "Channels enabled for ${enabled.displayName}",
    )
}

internal fun reduceCreatedCategory(
    current: WorkspaceUiState,
    workspaceGroupDid: String,
    created: CategoryRecordDto,
): WorkspaceUiState =
    current.copy(
        isMutatingChannel = false,
        workspaces =
            current.workspaces.map { ws ->
                if (MlsSdkManager.canonicalDidEquals(ws.groupDid, workspaceGroupDid)) {
                    ws.copy(categories = (ws.categories + created).sortedBy { it.order })
                } else {
                    ws
                }
            },
        snackbarMessage = "Created category ${created.name}",
    )

internal fun reduceCreatedChannel(
    current: WorkspaceUiState,
    workspaceGroupDid: String,
    created: ChannelRecordDto,
): WorkspaceUiState {
    val sanitized =
        MlsOd1cBridge.stripStaticInviteSecretFromRecord(
            channel = created,
            od1cEnabled = current.archiveAndOd1c.od1cEnforcementEnabled,
        )
    return current.copy(
        isMutatingChannel = false,
        joinedConversationIds = current.joinedConversationIds + sanitized.conversationId,
        workspaces =
            current.workspaces.map { ws ->
                if (MlsSdkManager.canonicalDidEquals(ws.groupDid, workspaceGroupDid)) {
                    ws.copy(channels = (ws.channels + sanitized).sortedBy { it.order })
                } else {
                    ws
                }
            },
        snackbarMessage = "Created #${sanitized.name}",
    )
}

internal fun reduceUpdatedChannel(
    current: WorkspaceUiState,
    workspaceGroupDid: String,
    updated: ChannelRecordDto,
): WorkspaceUiState {
    val sanitized =
        MlsOd1cBridge.stripStaticInviteSecretFromRecord(
            channel = updated,
            od1cEnabled = current.archiveAndOd1c.od1cEnforcementEnabled,
        )
    return current.copy(
        isMutatingChannel = false,
        workspaces =
            current.workspaces.map { ws ->
                if (MlsSdkManager.canonicalDidEquals(ws.groupDid, workspaceGroupDid)) {
                    ws.copy(
                        channels =
                            ws.channels
                                .map { ch ->
                                    if (ch.rkey == sanitized.rkey && ch.spaceUri == sanitized.spaceUri) sanitized else ch
                                }.sortedBy { it.order },
                    )
                } else {
                    ws
                }
            },
        snackbarMessage = "Updated #${sanitized.name}",
    )
}

internal fun reduceJoinedWorkspaceResult(
    current: WorkspaceUiState,
    workspaces: List<WorkspaceSummary>,
    withoutChannels: List<JoinedGroupWithoutChannels>,
    matched: WorkspaceSummary?,
): WorkspaceUiState {
    val base =
        reduceWorkspaceList(current, workspaces).copy(
            isOptedIn = true,
            joinedGroupsWithoutChannels = withoutChannels,
            isJoiningWorkspace = false,
            showCreateJoinSheet = false,
        )
    return if (matched != null) {
        base.copy(
            selectedDestination = WorkspaceDestination.Workspace(matched.groupDid),
            snackbarMessage = "Opened ${matched.displayName}",
        )
    } else {
        base.copy(snackbarMessage = "Joined group. Ask an admin to enable channels if none appear yet.")
    }
}

internal fun mapWorkspaceError(
    throwable: Throwable,
    fallback: String,
): String =
    when (throwable) {
        is WorkspaceAdmissionException -> throwable.userMessage
        else ->
            MlsOd1cBridge.userMessageForOd1cError(throwable)
                ?: UiErrorMapper.map(throwable, fallbackMessage = fallback).message
    }
