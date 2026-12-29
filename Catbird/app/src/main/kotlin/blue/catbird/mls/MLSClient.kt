package blue.catbird.mls

import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Exception surfaced when an account hits the active MLS device cap.
 */
class DeviceLimitReachedException(
    message: String,
) : RuntimeException(message)

/**
 * Thin clean-slate adapter delegating Kotlin [MLSClient] call sites to
 * [MlsSdkManager] (`CatbirdMlsClient` + `WorkspaceClient`).
 */
@Suppress("TooManyFunctions")
@Singleton
class MLSClient
    @Inject
    constructor(
        private val sdkManager: MlsSdkManager,
    ) {
        val isInitialized: Boolean
            get() = sdkManager.clientOrNull() != null

        val isOptedIn: Boolean
            get() = sdkManager.isMlsChatEnabled()

        fun sdkManager(): MlsSdkManager = sdkManager

        suspend fun createConversation(
            memberDids: List<String>,
            title: String? = null,
        ): ConversationEntity = sdkManager.createConversation(memberDids = memberDids, title = title)

        suspend fun addMembers(
            conversationId: String,
            dids: List<String>,
        ) {
            sdkManager.addMembers(conversationId, dids)
        }

        suspend fun removeMembers(
            conversationId: String,
            dids: List<String>,
        ) {
            sdkManager.removeMembers(conversationId, dids)
        }

        suspend fun leaveConversation(conversationId: String) {
            sdkManager.leaveConversation(conversationId)
        }

        suspend fun sendMessage(
            conversationId: String,
            text: String,
            replyToMessageId: String? = null,
        ): MessageEntity = sdkManager.sendTextMessage(conversationId, text, replyToMessageId)

        suspend fun sendPayloadJson(
            conversationId: String,
            payloadJson: String,
        ): MessageEntity = sdkManager.sendPayloadJson(conversationId, payloadJson)

        suspend fun updateGroupMetadata(
            conversationId: String,
            title: String?,
            description: String?,
        ) {
            sdkManager.updateGroupMetadata(conversationId, title, description)
        }

        suspend fun isConversationPendingInvitation(conversationId: String): Boolean =
            sdkManager.isConversationPendingInvitation(conversationId)

        suspend fun acceptConversation(conversationId: String) {
            sdkManager.acceptInvitationByConvoOrRequestId(conversationId)
        }

        suspend fun syncNow() {
            sdkManager.sync()
        }

        fun shutdown() {
            sdkManager.closeActiveClient()
        }

        // -- Atmosphere Groups Workspaces & MLS Channels --

        fun setSessionMemberDid(approvingMemberDid: String?) {
            sdkManager.setSessionMemberDid(approvingMemberDid)
        }

        fun sessionMlsRouting(): MlsSessionRouting = sdkManager.sessionMlsRouting()

        suspend fun requestWorkspaceAdmission(
            groupHostDid: String? = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_DID,
        ): WorkspaceAdmissionResponse = sdkManager.requestWorkspaceAdmission(groupHostDid = groupHostDid)

        suspend fun createWorkspace(
            input: CreateWorkspaceInput,
            autoRequestAdmission: Boolean = true,
        ): WorkspaceSummary = sdkManager.createWorkspace(input = input, autoRequestAdmission = autoRequestAdmission)

        suspend fun enableChannelsForGroup(input: EnableChannelsInput): WorkspaceSummary = sdkManager.enableChannelsForGroup(input)

        suspend fun requestJoinWorkspace(
            rawTarget: String,
            inviteUri: String? = null,
            message: String? = null,
        ): WorkspaceJoinOutcome = sdkManager.requestJoinWorkspace(rawTarget = rawTarget, inviteUri = inviteUri, message = message)

        suspend fun discoverJoinedGroupsPartitioned(): WorkspaceDiscoveryResult = sdkManager.discoverJoinedGroupsPartitioned()

        suspend fun listWorkspaces(): List<WorkspaceSummary> = sdkManager.listWorkspaces()

        suspend fun listJoinedGroupsWithoutChannels(): List<JoinedGroupWithoutChannels> = sdkManager.listJoinedGroupsWithoutChannels()

        suspend fun createCategory(
            groupDid: String,
            hostOrigin: String,
            hostDid: String,
            name: String,
            order: Long,
            collapsedByDefault: Boolean = false,
        ): CategoryRecordDto =
            sdkManager.createCategory(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                name = name,
                order = order,
                collapsedByDefault = collapsedByDefault,
            )

        suspend fun createChannel(input: CreateChannelInput): ChannelRecordDto = sdkManager.createChannel(input)

        suspend fun joinChannel(input: JoinChannelInput): RedeemInviteLinkResult = sdkManager.joinChannel(input)

        suspend fun updateChannelCategory(input: UpdateChannelCategoryInput): ChannelRecordDto = sdkManager.updateChannelCategory(input)

        suspend fun inspectWorkspaceChannelDrift(
            groupDid: String,
            hostOrigin: String,
            hostDid: String,
            channelSpaceUri: String,
            channelRkey: String,
            conversationId: String,
        ): WorkspaceDriftReport =
            sdkManager.inspectWorkspaceChannelDrift(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                channelSpaceUri = channelSpaceUri,
                channelRkey = channelRkey,
                conversationId = conversationId,
            )

        suspend fun reconcileWorkspaceChannel(
            groupDid: String,
            hostOrigin: String,
            hostDid: String,
            channelSpaceUri: String,
            channelRkey: String,
            conversationId: String,
        ): ChannelReconciliationOutcome =
            sdkManager.reconcileWorkspaceChannel(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                channelSpaceUri = channelSpaceUri,
                channelRkey = channelRkey,
                conversationId = conversationId,
            )

        suspend fun reconcileWorkspaceEjection(
            groupDid: String,
            hostOrigin: String,
            hostDid: String,
            ejectedDid: String,
            ejectedPriorRoles: List<String>? = null,
        ): List<ChannelReconciliationOutcome> =
            sdkManager.reconcileWorkspaceEjection(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                ejectedDid = ejectedDid,
                ejectedPriorRoles = ejectedPriorRoles,
            )

        suspend fun setLocalBlockedDids(blockedDids: List<String>) {
            sdkManager.setLocalBlockedDids(blockedDids)
        }

        suspend fun listLocalBlockedDids(): List<String> = sdkManager.listLocalBlockedDids()

        suspend fun isSenderLocallyBlockedInChannel(
            conversationId: String,
            senderDid: String,
        ): Boolean = sdkManager.isSenderLocallyBlockedInChannel(conversationId, senderDid)

        suspend fun listChannelMessagesWithBlockFlags(
            conversationId: String,
            beforeSeq: Long? = null,
            limit: UInt = 50u,
        ): List<ChannelMessageRow> = sdkManager.listChannelMessagesWithBlockFlags(conversationId, beforeSeq, limit)

        suspend fun listPostPolicyRejections(conversationId: String): List<PostPolicyRejectionRecord> =
            sdkManager.listPostPolicyRejections(conversationId)

        fun cacheWorkspaceHostHint(
            groupDid: String,
            hostOrigin: String,
            hostDid: String,
        ) {
            sdkManager.cacheWorkspaceHostHint(groupDid, hostOrigin, hostDid)
        }

        // -- Wave 2 Scalable MLS Channels (`Spec §6.2–§6.5`) --

        suspend fun getConversationRosterPage(
            conversationId: String,
            cursor: String? = null,
            limit: UInt? = MlsWorkspaceBridge.CHANNEL_ROSTER_PAGE_LIMIT,
            rosterVersion: Long? = null,
        ): PaginatedRosterPage =
            sdkManager.getConversationRosterPage(
                conversationId = conversationId,
                cursor = cursor,
                limit = limit,
                rosterVersion = rosterVersion,
            )

        suspend fun fetchCompleteConversationRoster(conversationId: String): PaginatedRosterPage =
            sdkManager.fetchCompleteConversationRoster(conversationId)

        suspend fun getChannelVerificationProgress(conversationId: String): ChannelVerificationProgress =
            sdkManager.getChannelVerificationProgress(conversationId)

        suspend fun advanceChannelD1VerificationBacklog(
            conversationId: String,
            maxDids: UInt? = MlsWorkspaceBridge.CHANNEL_D1_BACKLOG_BATCH_SIZE,
        ): ChannelVerificationProgress = sdkManager.advanceChannelD1VerificationBacklog(conversationId, maxDids)

        suspend fun listChannelD1QuarantinedEntries(conversationId: String): List<ChannelD1QuarantineRecord> =
            sdkManager.listChannelD1QuarantinedEntries(conversationId)

        suspend fun getChannelNotificationMode(conversationId: String): ChannelNotificationMode =
            sdkManager.getChannelNotificationMode(conversationId)

        suspend fun setChannelNotificationMode(
            conversationId: String,
            mode: ChannelNotificationMode,
        ): ChannelNotificationMode = sdkManager.setChannelNotificationMode(conversationId, mode)

        suspend fun fetchChannelNotificationMode(conversationId: String): ChannelNotificationMode =
            sdkManager.fetchChannelNotificationMode(conversationId)

        suspend fun listDormantChannelLeaves(conversationId: String): List<ChannelRosterLeaf> =
            sdkManager.listDormantChannelLeaves(conversationId)

        suspend fun cleanupDormantChannelLeaves(
            conversationId: String,
            maxRemovals: UInt = MlsWorkspaceBridge.MAX_DORMANT_LEAF_CLEANUP_BATCH,
        ): UInt = sdkManager.cleanupDormantChannelLeaves(conversationId, maxRemovals)

        suspend fun autoRotateChannelInviteLinksIfNeeded(conversationId: String): List<InviteLinkInfo> =
            sdkManager.autoRotateChannelInviteLinksIfNeeded(conversationId)

        // -- Wave 3 Partridge v2 Channel Archives (`Spec §7`, `§11 Phase 3`) --

        suspend fun getChannelEraState(conversationId: String): ChannelEraStateDto = sdkManager.getChannelEraState(conversationId)

        suspend fun setChannelHistoryVisibility(
            conversationId: String,
            visibility: ChannelHistoryVisibilityDto,
        ): ChannelEraStateDto = sdkManager.setChannelHistoryVisibility(conversationId, visibility)

        suspend fun getChannelHistoryVisibility(conversationId: String): ChannelHistoryVisibilityDto =
            sdkManager.getChannelHistoryVisibility(conversationId)

        suspend fun setChannelArchiveIndexerConfig(
            conversationId: String,
            archiveIndexerDid: String?,
            archiveIndexerEndpoint: String?,
        ) {
            sdkManager.setChannelArchiveIndexerConfig(
                conversationId = conversationId,
                archiveIndexerDid = archiveIndexerDid,
                archiveIndexerEndpoint = archiveIndexerEndpoint,
            )
        }

        suspend fun getChannelArchiveIndexerConfig(conversationId: String): ChannelArchiveIndexerConfig =
            sdkManager.getChannelArchiveIndexerConfig(conversationId)

        suspend fun requestChannelEraRoll(conversationId: String): ChannelEraStateDto = sdkManager.requestChannelEraRoll(conversationId)

        suspend fun getChannelArchiveToken(
            conversationId: String,
            generation: ULong,
            archiveIndexerDid: String? = null,
        ): CachedChannelArchiveToken =
            sdkManager.getChannelArchiveToken(
                conversationId = conversationId,
                generation = generation,
                archiveIndexerDid = archiveIndexerDid,
            )

        suspend fun flushChannelArchiveV2(conversationId: String): ChannelArchiveFlushReport =
            sdkManager.flushChannelArchiveV2(conversationId)

        suspend fun flushChannelKeyringToMailbox(
            conversationId: String,
            force: Boolean = false,
        ): UInt = sdkManager.flushChannelKeyringToMailbox(conversationId, force)

        suspend fun restoreChannelKeyringFromMailbox(conversationId: String): UInt =
            sdkManager.restoreChannelKeyringFromMailbox(conversationId)

        suspend fun fetchChannelScrollbackPage(
            conversationId: String,
            beforeSeq: ULong? = null,
            afterSeq: ULong? = null,
            eraId: ULong? = null,
            limit: UInt? = MlsChannelArchiveBridge.CHANNEL_SCROLLBACK_PAGE_LIMIT,
        ): ChannelScrollbackPage =
            sdkManager.fetchChannelScrollbackPage(
                conversationId = conversationId,
                beforeSeq = beforeSeq,
                afterSeq = afterSeq,
                eraId = eraId,
                limit = limit,
            )

        fun verifyPartridgeV2GoldenVectors(vectorsJson: String): PartridgeV2GoldenVectorReport =
            sdkManager.verifyPartridgeV2GoldenVectors(vectorsJson)

        // -- Wave 4 OD-1C Server-Side Delegation-Token Enforcement (`Spec §5.2–§5.5`, `§11 Phase 4`) --

        suspend fun setOd1cEnforcementEnabled(enabled: Boolean) {
            sdkManager.setOd1cEnforcementEnabled(enabled)
        }

        suspend fun isOd1cEnforcementEnabled(): Boolean = sdkManager.isOd1cEnforcementEnabled()

        suspend fun setChannelOd1cEnabled(
            conversationId: String,
            enabled: Boolean,
        ) {
            sdkManager.setChannelOd1cEnabled(conversationId, enabled)
        }

        suspend fun isChannelOd1cEnabled(conversationId: String): Boolean = sdkManager.isChannelOd1cEnabled(conversationId)

        suspend fun setWorkspaceBinding(
            conversationId: String,
            binding: WorkspaceBinding,
        ): SetWorkspaceBindingResult = sdkManager.setWorkspaceBinding(conversationId, binding)

        suspend fun joinChannelWithDelegation(input: JoinChannelOd1cInput): RedeemInviteLinkResult =
            sdkManager.joinChannelWithDelegation(input)

        suspend fun stripChannelInviteSecret(
            groupDid: String,
            hostOrigin: String,
            hostDid: String,
            channelSpaceUri: String,
            channelRkey: String,
        ): ChannelRecordDto =
            sdkManager.stripChannelInviteSecret(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                channelSpaceUri = channelSpaceUri,
                channelRkey = channelRkey,
            )

        suspend fun mintChannelDelegationToken(
            channelSpaceUri: String,
            groupDid: String,
        ): String = sdkManager.mintChannelDelegationToken(channelSpaceUri, groupDid)

        suspend fun tryAcquireDelegationRefreshSlot(
            channelSpaceUri: String,
            groupDid: String,
            holderId: String,
            slotTtlMs: Long? = null,
        ): DelegationRefreshSlotAcquisition =
            sdkManager.tryAcquireDelegationRefreshSlot(
                channelSpaceUri = channelSpaceUri,
                groupDid = groupDid,
                holderId = holderId,
                slotTtlMs = slotTtlMs,
            )

        suspend fun releaseDelegationRefreshSlot(
            channelSpaceUri: String,
            holderId: String,
        ) {
            sdkManager.releaseDelegationRefreshSlot(channelSpaceUri, holderId)
        }

        suspend fun recordDelegationLease(
            channelSpaceUri: String,
            groupDid: String,
            leaseTtlMs: Long? = null,
        ): ChannelDelegationLeaseRecord =
            sdkManager.recordDelegationLease(
                channelSpaceUri = channelSpaceUri,
                groupDid = groupDid,
                leaseTtlMs = leaseTtlMs,
            )

        suspend fun getChannelDelegationLease(channelSpaceUri: String): ChannelDelegationLeaseRecord? =
            sdkManager.getChannelDelegationLease(channelSpaceUri)

        suspend fun getSpaceAuthOutageState(channelSpaceUri: String): ChannelAuthOutageState =
            sdkManager.getSpaceAuthOutageState(channelSpaceUri)

        suspend fun getChannelAuthOutageState(conversationId: String): ChannelAuthOutageState =
            sdkManager.getChannelAuthOutageState(conversationId)

        suspend fun listActiveChannelAuthOutages(): List<ChannelAuthOutageState> = sdkManager.listActiveChannelAuthOutages()
    }
