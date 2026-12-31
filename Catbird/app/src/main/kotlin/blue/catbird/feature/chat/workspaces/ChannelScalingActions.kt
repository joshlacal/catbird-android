package blue.catbird.feature.chat.workspaces

import blue.catbird.mls.ChannelNotificationMode
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsWorkspaceBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber

/**
 * Cohesive Wave 2 channel scaling action coordinator delegated from [WorkspaceViewModel]
 * so paginated roster, `D-1` background verification, dormant-leaf cleanup, and per-channel
 * notification modes stay cleanly separated from Wave 1 workspace CRUD.
 */
internal class ChannelScalingActions(
    private val mlsClient: MLSClient,
    private val uiState: MutableStateFlow<WorkspaceUiState>,
    private val launchIo: (
        onStart: ((WorkspaceUiState) -> WorkspaceUiState)?,
        onError: (Exception) -> Unit,
        block: suspend () -> Unit,
    ) -> Unit,
) {
    private fun canRunCall(): Boolean =
        mlsClient.isInitialized &&
            uiState.value.sessionState !is WorkspaceSessionState.ActingAsGroupMemberSignInRequired

    private fun updateScaling(transform: (ChannelScalingUiState) -> ChannelScalingUiState) {
        uiState.update { current -> current.copy(scaling = transform(current.scaling)) }
    }

    private fun updateRoster(
        conversationId: String,
        transform: (ChannelMemberDrawerState) -> ChannelMemberDrawerState,
    ) {
        updateScaling { scaling ->
            val prev = scaling.rosterByConversationId[conversationId] ?: ChannelMemberDrawerState(conversationId)
            val updated = transform(prev)
            scaling.copy(rosterByConversationId = scaling.rosterByConversationId + (conversationId to updated))
        }
    }

    fun refreshRoster(conversationId: String) {
        if (!canRunCall()) return
        launchIo(
            { current ->
                val prev = current.scaling.rosterByConversationId[conversationId] ?: ChannelMemberDrawerState(conversationId)
                val updated = prev.copy(isLoadingInitial = true, isLoadingMore = false, errorMessage = null)
                val nextMap = current.scaling.rosterByConversationId + (conversationId to updated)
                current.copy(scaling = current.scaling.copy(rosterByConversationId = nextMap))
            },
            { err ->
                Timber.w(err, "Failed to load channel roster for %s", conversationId)
                updateRoster(conversationId) {
                    it.copy(
                        isLoadingInitial = false,
                        isLoadingMore = false,
                        errorMessage = mapWorkspaceError(err, "Couldn't load channel members."),
                    )
                }
            },
        ) {
            val loaded =
                fetchRosterPageWithSnapshotRestart(
                    initialCursor = null,
                    initialRosterVersion = null,
                ) { cursor, rosterVersion ->
                    mlsClient.getConversationRosterPage(
                        conversationId = conversationId,
                        cursor = cursor,
                        limit = MlsWorkspaceBridge.CHANNEL_ROSTER_PAGE_LIMIT,
                        rosterVersion = rosterVersion,
                    )
                }
            updateRoster(conversationId) { prev ->
                mergeRosterPage(prev, loaded.page, append = false, restarted = loaded.restarted)
            }
        }
    }

    fun loadMoreRoster(conversationId: String) {
        val existing = uiState.value.scaling.rosterByConversationId[conversationId]
        val nextCursor = existing?.nextCursor?.takeIf { it.isNotBlank() }
        val eligible =
            canRunCall() &&
                existing != null &&
                nextCursor != null &&
                !existing.isLoadingInitial &&
                !existing.isLoadingMore
        if (!eligible) return

        val cursorToFetch = nextCursor
        val pinnedVersion = existing.rosterVersion
        launchIo(
            { current ->
                val prev = current.scaling.rosterByConversationId[conversationId] ?: return@launchIo current
                val updated = prev.copy(isLoadingMore = true, errorMessage = null)
                val nextMap = current.scaling.rosterByConversationId + (conversationId to updated)
                current.copy(scaling = current.scaling.copy(rosterByConversationId = nextMap))
            },
            { err ->
                Timber.w(err, "Failed to load next channel roster page for %s", conversationId)
                updateRoster(conversationId) {
                    it.copy(
                        isLoadingMore = false,
                        errorMessage = mapWorkspaceError(err, "Couldn't load more members."),
                    )
                }
            },
        ) {
            val loaded =
                fetchRosterPageWithSnapshotRestart(
                    initialCursor = cursorToFetch,
                    initialRosterVersion = pinnedVersion,
                ) { cursor, rosterVersion ->
                    mlsClient.getConversationRosterPage(
                        conversationId = conversationId,
                        cursor = cursor,
                        limit = MlsWorkspaceBridge.CHANNEL_ROSTER_PAGE_LIMIT,
                        rosterVersion = rosterVersion,
                    )
                }
            updateRoster(conversationId) { prev ->
                mergeRosterPage(prev, loaded.page, append = !loaded.restarted, restarted = loaded.restarted)
            }
        }
    }

    fun refreshD1Verification(
        conversationId: String,
        autoAdvanceBacklog: Boolean = false,
    ) {
        if (!canRunCall()) return
        launchIo(
            null,
            { err -> Timber.d(err, "Channel D-1 verification status unavailable for %s", conversationId) },
        ) {
            val progress = mlsClient.getChannelVerificationProgress(conversationId)
            val quarantined = runCatching { mlsClient.listChannelD1QuarantinedEntries(conversationId) }.getOrDefault(emptyList())
            updateScaling { scaling ->
                scaling.copy(
                    d1ProgressByConversationId = scaling.d1ProgressByConversationId + (conversationId to progress),
                    d1QuarantinedByConversationId = scaling.d1QuarantinedByConversationId + (conversationId to quarantined),
                )
            }
            if (autoAdvanceBacklog && !progress.fullyVerified && progress.pendingLeaves > 0u) {
                advanceD1Verification(conversationId)
            }
        }
    }

    fun advanceD1Verification(
        conversationId: String,
        maxDids: UInt = MlsWorkspaceBridge.CHANNEL_D1_BACKLOG_BATCH_SIZE,
    ) {
        if (!canRunCall() || conversationId in uiState.value.scaling.advancingD1ConversationIds) return
        launchIo(
            { current ->
                val nextIds = current.scaling.advancingD1ConversationIds + conversationId
                current.copy(scaling = current.scaling.copy(advancingD1ConversationIds = nextIds))
            },
            { err ->
                Timber.w(err, "Background D-1 verification pass failed for %s", conversationId)
                updateScaling { it.copy(advancingD1ConversationIds = it.advancingD1ConversationIds - conversationId) }
            },
        ) {
            val updated = mlsClient.advanceChannelD1VerificationBacklog(conversationId, maxDids)
            val quarantined = runCatching { mlsClient.listChannelD1QuarantinedEntries(conversationId) }.getOrDefault(emptyList())
            updateScaling { scaling ->
                scaling.copy(
                    d1ProgressByConversationId = scaling.d1ProgressByConversationId + (conversationId to updated),
                    d1QuarantinedByConversationId = scaling.d1QuarantinedByConversationId + (conversationId to quarantined),
                    advancingD1ConversationIds = scaling.advancingD1ConversationIds - conversationId,
                )
            }
        }
    }

    fun loadNotificationMode(conversationId: String) {
        if (!canRunCall()) return
        launchIo(
            null,
            { err -> Timber.d(err, "Channel notification mode lookup deferred for %s", conversationId) },
        ) {
            val localMode = runCatching { mlsClient.getChannelNotificationMode(conversationId) }.getOrNull()
            if (localMode != null) {
                updateScaling { scaling ->
                    scaling.copy(
                        notificationModeByConversationId = scaling.notificationModeByConversationId + (conversationId to localMode),
                    )
                }
            }
            val remoteMode = runCatching { mlsClient.fetchChannelNotificationMode(conversationId) }.getOrNull()
            if (remoteMode != null) {
                updateScaling { scaling ->
                    scaling.copy(
                        notificationModeByConversationId = scaling.notificationModeByConversationId + (conversationId to remoteMode),
                    )
                }
            }
        }
    }

    fun setNotificationMode(
        conversationId: String,
        mode: ChannelNotificationMode,
    ) {
        if (!canRunCall()) return
        val previous = uiState.value.scaling.notificationModeByConversationId[conversationId]
        launchIo(
            { current ->
                val nextModes = current.scaling.notificationModeByConversationId + (conversationId to mode)
                val nextUpdating = current.scaling.updatingNotificationModeIds + conversationId
                current.copy(
                    scaling =
                        current.scaling.copy(
                            notificationModeByConversationId = nextModes,
                            updatingNotificationModeIds = nextUpdating,
                        ),
                )
            },
            { err ->
                Timber.w(err, "Failed to update channel notification mode for %s", conversationId)
                uiState.update { current ->
                    val reverted =
                        if (previous != null) {
                            current.scaling.notificationModeByConversationId + (conversationId to previous)
                        } else {
                            current.scaling.notificationModeByConversationId - conversationId
                        }
                    current.copy(
                        scaling =
                            current.scaling.copy(
                                notificationModeByConversationId = reverted,
                                updatingNotificationModeIds = current.scaling.updatingNotificationModeIds - conversationId,
                            ),
                        errorMessage = mapWorkspaceError(err, "Couldn't update channel notification preference."),
                    )
                }
            },
        ) {
            val persisted = mlsClient.setChannelNotificationMode(conversationId, mode)
            updateScaling { scaling ->
                scaling.copy(
                    notificationModeByConversationId = scaling.notificationModeByConversationId + (conversationId to persisted),
                    updatingNotificationModeIds = scaling.updatingNotificationModeIds - conversationId,
                )
            }
        }
    }

    fun cleanupDormantLeaves(
        conversationId: String,
        maxRemovals: UInt = MlsWorkspaceBridge.MAX_DORMANT_LEAF_CLEANUP_BATCH,
    ) {
        if (!canRunCall()) return
        launchIo(
            { current ->
                val prev = current.scaling.rosterByConversationId[conversationId] ?: ChannelMemberDrawerState(conversationId)
                val updated = prev.copy(isCleaningDormantLeaves = true, errorMessage = null)
                val nextMap = current.scaling.rosterByConversationId + (conversationId to updated)
                current.copy(scaling = current.scaling.copy(rosterByConversationId = nextMap))
            },
            { err ->
                Timber.w(err, "Dormant channel leaf cleanup failed for %s", conversationId)
                updateRoster(conversationId) {
                    it.copy(
                        isCleaningDormantLeaves = false,
                        errorMessage = mapWorkspaceError(err, "Couldn't clean up dormant devices."),
                    )
                }
            },
        ) {
            val removed = mlsClient.cleanupDormantChannelLeaves(conversationId, maxRemovals).toInt()
            uiState.update { current ->
                val prev = current.scaling.rosterByConversationId[conversationId] ?: ChannelMemberDrawerState(conversationId)
                val updated = prev.copy(isCleaningDormantLeaves = false, lastCleanedDormantCount = removed)
                val nextMap = current.scaling.rosterByConversationId + (conversationId to updated)
                current.copy(
                    scaling = current.scaling.copy(rosterByConversationId = nextMap),
                    snackbarMessage = "Cleaned up $removed dormant channel devices",
                )
            }
            refreshRoster(conversationId)
        }
    }
}
