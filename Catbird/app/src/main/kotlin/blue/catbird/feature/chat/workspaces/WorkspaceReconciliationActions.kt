package blue.catbird.feature.chat.workspaces

import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.MLSClient
import blue.catbird.mls.WorkspaceSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber

/**
 * Cohesive drift-inspection, channel roster reconciliation, and ejection rotation coordinator
 * delegated from [WorkspaceViewModel].
 */
internal class WorkspaceReconciliationActions(
    private val mlsClient: MLSClient,
    private val uiState: MutableStateFlow<WorkspaceUiState>,
    private val launchIo: (
        onStart: ((WorkspaceUiState) -> WorkspaceUiState)?,
        onError: (Exception) -> Unit,
        block: suspend () -> Unit,
    ) -> Unit,
) {
    fun inspectChannelDrift(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        launchIo(
            null,
            { e ->
                Timber.w(e, "Failed to inspect channel drift for %s", channel.conversationId)
                uiState.update { current ->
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
            uiState.update { current ->
                current.copy(driftReportsByConversationId = current.driftReportsByConversationId + (channel.conversationId to report))
            }
        }
    }

    fun reconcileChannel(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        launchIo(
            { it.copy(reconcilingConversationIds = it.reconcilingConversationIds + channel.conversationId) },
            { e ->
                Timber.e(e, "Failed to reconcile channel %s", channel.conversationId)
                uiState.update { current ->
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
            uiState.update { current ->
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
        launchIo(
            { it.copy(isMutatingChannel = true, errorMessage = null) },
            { e ->
                Timber.e(e, "Couldn't complete ejection cleanup.")
                uiState.update {
                    it.copy(
                        isMutatingChannel = false,
                        errorMessage = mapWorkspaceError(e, "Couldn't complete ejection cleanup."),
                    )
                }
            },
        ) {
            val outcomes =
                mlsClient.reconcileWorkspaceEjection(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    ejectedDid = ejectedDid,
                    ejectedPriorRoles = ejectedPriorRoles,
                )
            uiState.update { current ->
                current.copy(
                    isMutatingChannel = false,
                    snackbarMessage = "Rotated ${outcomes.size} workspace channels after ejection",
                )
            }
        }
    }
}
