package blue.catbird.feature.chat.workspaces

import blue.catbird.mls.ChannelAuthOutageState
import blue.catbird.mls.ChannelEraStateDto
import blue.catbird.mls.ChannelHistoryVisibilityDto
import blue.catbird.mls.ChannelRecordDto
import blue.catbird.mls.JoinChannelOd1cInput
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MlsChannelArchiveBridge
import blue.catbird.mls.MlsOd1cBridge
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.RedeemInviteLinkOutcomeDto
import blue.catbird.mls.WorkspaceSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber

/**
 * Cohesive Wave 3 + Wave 4 action coordinator delegated from [WorkspaceViewModel]:
 * - Wave 3 Partridge v2 archive scrollback (`fetchChannelScrollbackPage`), era state, era roll,
 *   Archive Indexer configuration, and `historyVisibility` (`Shared | RollingDays | FromJoin`).
 * - Wave 4 `OD-1C` global enforcement toggle, admin `setWorkspaceBinding`, static `inviteSecret`
 *   stripping, and Policy B stale-allow outage banner synchronization.
 */
@Suppress("TooManyFunctions")
internal class ChannelArchiveAndOd1cActions(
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

    private fun updateArchiveAndOd1c(transform: (ChannelArchiveAndOd1cUiState) -> ChannelArchiveAndOd1cUiState) {
        uiState.update { current -> current.copy(archiveAndOd1c = transform(current.archiveAndOd1c)) }
    }

    private fun updateArchive(
        conversationId: String,
        transform: (ChannelArchiveScrollbackState) -> ChannelArchiveScrollbackState,
    ) {
        updateArchiveAndOd1c { state ->
            val prev = state.archiveByConversationId[conversationId] ?: ChannelArchiveScrollbackState(conversationId)
            state.copy(archiveByConversationId = state.archiveByConversationId + (conversationId to transform(prev)))
        }
    }

    fun loadArchiveState(
        conversationId: String,
        workspaceArchiveIndexerDid: String? = null,
    ) {
        if (!canRunCall()) return
        launchIo(
            null,
            { err -> Timber.d(err, "Channel archive state unavailable for %s", conversationId) },
        ) {
            val currentConfig = runCatching { mlsClient.getChannelArchiveIndexerConfig(conversationId) }.getOrNull()
            val desiredDid = workspaceArchiveIndexerDid?.trim()?.takeIf { it.isNotEmpty() }
            if (desiredDid != null && currentConfig?.archiveIndexerDid.isNullOrBlank()) {
                val desiredEndpoint = MlsChannelArchiveBridge.resolveArchiveIndexerEndpoint(desiredDid)
                runCatching {
                    mlsClient.setChannelArchiveIndexerConfig(
                        conversationId = conversationId,
                        archiveIndexerDid = desiredDid,
                        archiveIndexerEndpoint = desiredEndpoint,
                    )
                }.onFailure { Timber.w(it, "Failed to apply workspace Archive Indexer config for %s", conversationId) }
            }
            val eraState = runCatching { mlsClient.getChannelEraState(conversationId) }.getOrNull()
            val visibility = runCatching { mlsClient.getChannelHistoryVisibility(conversationId) }.getOrNull()
            val resolvedConfig =
                runCatching { mlsClient.getChannelArchiveIndexerConfig(conversationId) }.getOrNull() ?: currentConfig
            updateArchive(conversationId) { prev ->
                prev.copy(
                    eraState = eraState ?: prev.eraState,
                    historyVisibility = visibility ?: eraState?.historyVisibility ?: prev.historyVisibility,
                    indexerConfig = resolvedConfig ?: prev.indexerConfig,
                )
            }
        }
    }

    fun loadScrollbackPage(
        conversationId: String,
        beforeSeq: ULong? = null,
        eraId: ULong? = null,
        limit: UInt = MlsChannelArchiveBridge.CHANNEL_SCROLLBACK_PAGE_LIMIT,
    ) {
        val existing = uiState.value.archiveAndOd1c.archiveByConversationId[conversationId]
        if (!canRunCall() || shouldSkipScrollbackFetch(existing, beforeSeq)) return

        val effectiveBeforeSeq = beforeSeq ?: existing?.nextBeforeSeq
        launchIo(
            { current ->
                val prev =
                    current.archiveAndOd1c.archiveByConversationId[conversationId]
                        ?: ChannelArchiveScrollbackState(conversationId)
                val updated = prev.copy(isLoadingScrollback = true, errorMessage = null)
                current.copy(
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            archiveByConversationId =
                                current.archiveAndOd1c.archiveByConversationId + (conversationId to updated),
                        ),
                )
            },
            { err ->
                Timber.w(err, "Channel archive scrollback fetch failed for %s", conversationId)
                val mapped = mapWorkspaceError(err, "Couldn't load archived channel history.")
                updateArchiveAndOd1c { state ->
                    val prev = state.archiveByConversationId[conversationId] ?: ChannelArchiveScrollbackState(conversationId)
                    val updated = prev.copy(isLoadingScrollback = false, errorMessage = mapped)
                    state.copy(
                        archiveByConversationId = state.archiveByConversationId + (conversationId to updated),
                        spacesUnsupportedError =
                            if (MlsOd1cBridge.isSpacesUnsupportedByPdsError(err)) mapped else state.spacesUnsupportedError,
                    )
                }
            },
        ) {
            val page =
                mlsClient.fetchChannelScrollbackPage(
                    conversationId = conversationId,
                    beforeSeq = effectiveBeforeSeq,
                    afterSeq = null,
                    eraId = eraId,
                    limit = limit,
                )
            updateArchive(conversationId) { prev -> mergeScrollbackPage(prev, page) }
        }
    }

    fun setChannelHistoryVisibility(
        conversationId: String,
        visibility: ChannelHistoryVisibilityDto,
    ) {
        if (!canRunCall()) return
        launchIo(
            { current -> markArchiveUpdatingVisibility(current, conversationId, updating = true, errorMessage = null) },
            { err ->
                Timber.w(err, "Failed to update channel historyVisibility for %s", conversationId)
                val mapped = mapWorkspaceError(err, "Couldn't update channel history visibility.")
                uiState.update { current ->
                    markArchiveUpdatingVisibility(current, conversationId, updating = false, errorMessage = mapped)
                        .copy(errorMessage = mapped)
                }
            },
        ) {
            val eraState = mlsClient.setChannelHistoryVisibility(conversationId, visibility)
            uiState.update { current -> applyUpdatedHistoryVisibility(current, conversationId, eraState) }
        }
    }

    private fun shouldSkipScrollbackFetch(
        existing: ChannelArchiveScrollbackState?,
        beforeSeq: ULong?,
    ): Boolean {
        if (existing?.isLoadingScrollback == true) return true
        val exhausted = existing != null && existing.hasFetchedAnyPage && !existing.hasMore
        return beforeSeq == null && exhausted
    }

    private fun markArchiveUpdatingVisibility(
        current: WorkspaceUiState,
        conversationId: String,
        updating: Boolean,
        errorMessage: String?,
    ): WorkspaceUiState {
        val prev = current.archiveAndOd1c.archiveByConversationId[conversationId] ?: ChannelArchiveScrollbackState(conversationId)
        val updated = prev.copy(isUpdatingHistoryVisibility = updating, errorMessage = errorMessage)
        return current.copy(
            archiveAndOd1c =
                current.archiveAndOd1c.copy(
                    archiveByConversationId = current.archiveAndOd1c.archiveByConversationId + (conversationId to updated),
                ),
        )
    }

    private fun applyUpdatedHistoryVisibility(
        current: WorkspaceUiState,
        conversationId: String,
        eraState: ChannelEraStateDto,
    ): WorkspaceUiState {
        val (policy, rollingDays) = MlsChannelArchiveBridge.toChannelHistoryPolicyPair(eraState.historyVisibility)
        val prev = current.archiveAndOd1c.archiveByConversationId[conversationId] ?: ChannelArchiveScrollbackState(conversationId)
        val updatedArchive =
            prev.copy(
                eraState = eraState,
                historyVisibility = eraState.historyVisibility,
                isUpdatingHistoryVisibility = false,
                errorMessage = null,
            )
        val updatedWorkspaces =
            current.workspaces.map { ws ->
                ws.copy(
                    channels =
                        ws.channels.map { ch ->
                            if (ch.conversationId == conversationId) {
                                ch.copy(historyPolicy = policy, rollingDays = rollingDays)
                            } else {
                                ch
                            }
                        },
                )
            }
        return current.copy(
            workspaces = updatedWorkspaces,
            archiveAndOd1c =
                current.archiveAndOd1c.copy(
                    archiveByConversationId = current.archiveAndOd1c.archiveByConversationId + (conversationId to updatedArchive),
                ),
            snackbarMessage = "Updated channel history visibility",
        )
    }

    fun requestChannelEraRoll(conversationId: String) {
        if (!canRunCall()) return
        launchIo(
            { current ->
                val prev =
                    current.archiveAndOd1c.archiveByConversationId[conversationId]
                        ?: ChannelArchiveScrollbackState(conversationId)
                val updated = prev.copy(isRollingEra = true, errorMessage = null)
                current.copy(
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            archiveByConversationId =
                                current.archiveAndOd1c.archiveByConversationId + (conversationId to updated),
                        ),
                )
            },
            { err ->
                Timber.w(err, "Channel era roll failed for %s", conversationId)
                val mapped = mapWorkspaceError(err, "Couldn't roll archive era.")
                updateArchive(conversationId) { it.copy(isRollingEra = false, errorMessage = mapped) }
            },
        ) {
            val eraState = mlsClient.requestChannelEraRoll(conversationId)
            uiState.update { current ->
                val prev =
                    current.archiveAndOd1c.archiveByConversationId[conversationId]
                        ?: ChannelArchiveScrollbackState(conversationId)
                val updated =
                    prev.copy(
                        eraState = eraState,
                        historyVisibility = eraState.historyVisibility,
                        isRollingEra = false,
                        errorMessage = null,
                    )
                current.copy(
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            archiveByConversationId =
                                current.archiveAndOd1c.archiveByConversationId + (conversationId to updated),
                        ),
                    snackbarMessage = "Started archive era ${eraState.eraId}",
                )
            }
        }
    }

    fun refreshOd1cEnforcement() {
        if (!canRunCall()) return
        launchIo(
            null,
            { err -> Timber.d(err, "OD-1C enforcement check deferred") },
        ) {
            val enabled = mlsClient.isOd1cEnforcementEnabled()
            updateArchiveAndOd1c { it.copy(od1cEnforcementEnabled = enabled) }
        }
    }

    fun setOd1cEnforcementEnabled(enabled: Boolean) {
        if (!canRunCall()) return
        launchIo(
            { current ->
                current.copy(
                    archiveAndOd1c = current.archiveAndOd1c.copy(isUpdatingOd1cEnforcement = true),
                    errorMessage = null,
                )
            },
            { err ->
                Timber.w(err, "Failed to update OD-1C enforcement flag")
                uiState.update { current ->
                    current.copy(
                        archiveAndOd1c = current.archiveAndOd1c.copy(isUpdatingOd1cEnforcement = false),
                        errorMessage = mapWorkspaceError(err, "Couldn't update OD-1C channel enforcement."),
                    )
                }
            },
        ) {
            mlsClient.setOd1cEnforcementEnabled(enabled)
            uiState.update { current ->
                val updatedWorkspaces =
                    if (enabled) {
                        current.workspaces.map { ws ->
                            ws.copy(
                                channels =
                                    ws.channels.map { ch ->
                                        MlsOd1cBridge.stripStaticInviteSecretFromRecord(ch, od1cEnabled = true)
                                    },
                            )
                        }
                    } else {
                        current.workspaces
                    }
                current.copy(
                    workspaces = updatedWorkspaces,
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            od1cEnforcementEnabled = enabled,
                            isUpdatingOd1cEnforcement = false,
                        ),
                    snackbarMessage =
                        if (enabled) {
                            "Enabled verified OD-1C channel authorization"
                        } else {
                            "Disabled OD-1C channel enforcement"
                        },
                )
            }
        }
    }

    fun refreshChannelAuthOutage(conversationId: String) {
        if (!canRunCall()) return
        launchIo(
            null,
            { err -> Timber.d(err, "Channel auth outage status check skipped for %s", conversationId) },
        ) {
            val state = mlsClient.getChannelAuthOutageState(conversationId)
            applyChannelAuthOutageState(conversationId, state)
        }
    }

    fun applyChannelAuthOutageState(
        conversationId: String,
        state: ChannelAuthOutageState,
    ) {
        updateArchiveAndOd1c { current ->
            val nextMap =
                if (state.active || (state.retryAfterSeconds ?: 0uL) > 0uL) {
                    current.authOutageByConversationId + (conversationId to state)
                } else {
                    current.authOutageByConversationId - conversationId
                }
            current.copy(authOutageByConversationId = nextMap)
        }
    }

    fun setChannelWorkspaceBinding(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        if (!canRunCall()) return
        val binding = MlsOd1cBridge.buildWorkspaceBindingForChannel(workspace.groupDid, channel)
        launchIo(
            { current ->
                current.copy(
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            bindingConversationIds = current.archiveAndOd1c.bindingConversationIds + channel.conversationId,
                            spacesUnsupportedError = null,
                        ),
                    errorMessage = null,
                )
            },
            { err ->
                Timber.w(err, "setWorkspaceBinding failed for channel %s", channel.conversationId)
                val mapped = mapWorkspaceError(err, "Couldn't bind #${channel.name} to workspace Space.")
                uiState.update { current ->
                    current.copy(
                        archiveAndOd1c =
                            current.archiveAndOd1c.copy(
                                bindingConversationIds =
                                    current.archiveAndOd1c.bindingConversationIds - channel.conversationId,
                                spacesUnsupportedError =
                                    if (MlsOd1cBridge.isSpacesUnsupportedByPdsError(err)) {
                                        mapped
                                    } else {
                                        current.archiveAndOd1c.spacesUnsupportedError
                                    },
                            ),
                        errorMessage = mapped,
                    )
                }
            },
        ) {
            mlsClient.setWorkspaceBinding(channel.conversationId, binding)
            uiState.update { current ->
                current.copy(
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            bindingConversationIds = current.archiveAndOd1c.bindingConversationIds - channel.conversationId,
                        ),
                    snackbarMessage = "Bound #${channel.name} to workspace Space",
                )
            }
        }
    }

    fun joinChannelViaOd1c(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
        onOpenConversation: (String) -> Unit,
        onAdmitted: (WorkspaceSummary, ChannelRecordDto) -> Unit,
    ) {
        val approvalRequired = channel.inviteMode.equals("approvalRequired", ignoreCase = true)
        launchIo(
            {
                it.copy(
                    isMutatingChannel = true,
                    errorMessage = null,
                    archiveAndOd1c = it.archiveAndOd1c.copy(spacesUnsupportedError = null),
                )
            },
            { err -> handleOd1cJoinError(channel, err) },
        ) {
            val result =
                mlsClient.joinChannelWithDelegation(
                    JoinChannelOd1cInput(
                        groupDid = workspace.groupDid,
                        hostOrigin = workspace.hostOrigin,
                        hostDid = workspace.hostDid,
                        channelSpaceUri = channel.spaceUri,
                        channelRkey = channel.rkey,
                        conversationId = channel.conversationId,
                        sequencerDid = channel.sequencerDid,
                        approvalRequired = approvalRequired,
                    ),
                )
            handleOd1cJoinOutcome(workspace, channel, result.outcome, onOpenConversation, onAdmitted)
        }
    }

    private fun handleOd1cJoinError(
        channel: ChannelRecordDto,
        error: Exception,
    ) {
        Timber.e(error, "OD-1C join failed for #%s", channel.name)
        val mapped = mapWorkspaceError(error, "Couldn't join #${channel.name}.")
        uiState.update { current ->
            val nextSpacesError =
                if (MlsOd1cBridge.isSpacesUnsupportedByPdsError(error)) {
                    mapped
                } else {
                    current.archiveAndOd1c.spacesUnsupportedError
                }
            current.copy(
                isMutatingChannel = false,
                errorMessage = mapped,
                archiveAndOd1c = current.archiveAndOd1c.copy(spacesUnsupportedError = nextSpacesError),
            )
        }
    }

    private fun handleOd1cJoinOutcome(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
        outcome: RedeemInviteLinkOutcomeDto,
        onOpenConversation: (String) -> Unit,
        onAdmitted: (WorkspaceSummary, ChannelRecordDto) -> Unit,
    ) {
        if (outcome == RedeemInviteLinkOutcomeDto.JOIN_REQUESTED) {
            uiState.update { current ->
                current.copy(
                    isMutatingChannel = false,
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            pendingJoinRequestConversationIds =
                                current.archiveAndOd1c.pendingJoinRequestConversationIds + channel.conversationId,
                        ),
                    snackbarMessage = "Join request sent for #${channel.name} — waiting for approval",
                )
            }
        } else {
            uiState.update { current ->
                current.copy(
                    isMutatingChannel = false,
                    joinedConversationIds = current.joinedConversationIds + channel.conversationId,
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            pendingJoinRequestConversationIds =
                                current.archiveAndOd1c.pendingJoinRequestConversationIds - channel.conversationId,
                        ),
                )
            }
            onOpenConversation(channel.conversationId)
            onAdmitted(workspace, channel)
        }
    }

    fun stripChannelInviteSecret(
        workspace: WorkspaceSummary,
        channel: ChannelRecordDto,
    ) {
        if (!canRunCall()) return
        launchIo(
            { current ->
                current.copy(
                    archiveAndOd1c =
                        current.archiveAndOd1c.copy(
                            strippingSecretConversationIds =
                                current.archiveAndOd1c.strippingSecretConversationIds + channel.conversationId,
                        ),
                    errorMessage = null,
                )
            },
            { err ->
                Timber.w(err, "stripChannelInviteSecret failed for %s", channel.conversationId)
                uiState.update { current ->
                    current.copy(
                        archiveAndOd1c =
                            current.archiveAndOd1c.copy(
                                strippingSecretConversationIds =
                                    current.archiveAndOd1c.strippingSecretConversationIds - channel.conversationId,
                            ),
                        errorMessage = mapWorkspaceError(err, "Couldn't remove legacy invite secret."),
                    )
                }
            },
        ) {
            val stripped =
                mlsClient.stripChannelInviteSecret(
                    groupDid = workspace.groupDid,
                    hostOrigin = workspace.hostOrigin,
                    hostDid = workspace.hostDid,
                    channelSpaceUri = channel.spaceUri,
                    channelRkey = channel.rkey,
                )
            uiState.update { current -> applyStrippedChannelRecord(current, workspace.groupDid, channel, stripped) }
        }
    }

    private fun applyStrippedChannelRecord(
        current: WorkspaceUiState,
        groupDid: String,
        original: ChannelRecordDto,
        stripped: ChannelRecordDto,
    ): WorkspaceUiState {
        val updatedWorkspaces =
            current.workspaces.map { ws ->
                if (MlsSdkManager.canonicalDidEquals(ws.groupDid, groupDid)) {
                    ws.copy(
                        channels =
                            ws.channels
                                .map { ch ->
                                    if (ch.rkey == stripped.rkey && ch.spaceUri == stripped.spaceUri) stripped else ch
                                }.sortedBy { it.order },
                    )
                } else {
                    ws
                }
            }
        return current.copy(
            workspaces = updatedWorkspaces,
            archiveAndOd1c =
                current.archiveAndOd1c.copy(
                    strippingSecretConversationIds =
                        current.archiveAndOd1c.strippingSecretConversationIds - original.conversationId,
                ),
            snackbarMessage = "Removed static invite secret from #${original.name}",
        )
    }
}
