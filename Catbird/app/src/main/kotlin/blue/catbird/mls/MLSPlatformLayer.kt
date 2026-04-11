package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MessageEntity
import com.atproto.client.ATProtoClient
import com.atproto.core.types.ATIdentifier
import com.atproto.core.types.ATProtocolDate
import com.atproto.core.types.Bytes
import com.atproto.core.types.DID
import com.atproto.generated.AppBskyActorGetProfilesParameters
import com.atproto.generated.BlueCatbirdMlsChatCommitGroupChangeInput
import com.atproto.generated.BlueCatbirdMlsChatCommitGroupChangeKeyPackageHashEntry
import com.atproto.generated.BlueCatbirdMlsChatCreateConvoInput
import com.atproto.generated.BlueCatbirdMlsChatCreateConvoMetadataInput
import com.atproto.generated.BlueCatbirdMlsChatDefsConvoView
import com.atproto.generated.BlueCatbirdMlsChatGetConvosParameters
import com.atproto.generated.BlueCatbirdMlsChatGetGroupStateParameters
import com.atproto.generated.BlueCatbirdMlsChatGetKeyPackagesParameters
import com.atproto.generated.BlueCatbirdMlsChatGetKeyPackageStatusParameters
import com.atproto.generated.BlueCatbirdMlsChatGetMessagesParameters
import com.atproto.generated.BlueCatbirdMlsChatLeaveConvoInput
import com.atproto.generated.BlueCatbirdMlsChatListDevicesParameters
import com.atproto.generated.BlueCatbirdMlsChatPublishKeyPackagesInput
import com.atproto.generated.BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem
import com.atproto.generated.BlueCatbirdMlsChatRegisterDeviceInput
import com.atproto.generated.BlueCatbirdMlsChatRegisterDeviceKeyPackageItem
import com.atproto.generated.BlueCatbirdMlsChatRemoveDeviceInput
import com.atproto.generated.BlueCatbirdMlsChatSendMessageInput
import com.atproto.generated.getConvos
import com.atproto.generated.getGroupState
import com.atproto.generated.getKeyPackages
import com.atproto.generated.getKeyPackageStatus
import com.atproto.generated.getMessages
import com.atproto.generated.getProfiles
import com.atproto.generated.commitGroupChange
import com.atproto.generated.createConvo
import com.atproto.generated.leaveConvo
import com.atproto.generated.listDevices
import com.atproto.generated.publishKeyPackages
import com.atproto.generated.registerDevice
import com.atproto.generated.removeDevice
import com.atproto.generated.sendMessage
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSPlatformLayer @Inject constructor(
    private val sessionManager: SessionManager,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val memberDao: MemberDao,
    private val pendingMessageDao: PendingMessageDao,
    private val ownCommitDao: OwnCommitDao,
    private val atProtoClient: ATProtoClient,
    private val credentialStore: MLSCredentialStore,
) : OrchestratorStorageCallback, OrchestratorApiCallback, OrchestratorCredentialCallback {

    // ── OrchestratorStorageCallback ─────────────────────────────────────

    override fun ensureConversationExists(
        userDid: String, conversationId: String, groupId: String,
    ) = runBlocking {
        val existing = conversationDao.getConversation(conversationId)
        if (existing == null) {
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = conversationId,
                    currentUserDID = userDid,
                    groupId = groupId.toByteArray(),
                    epoch = 0L,
                    createdAt = Date(),
                    updatedAt = Date(),
                )
            )
            Timber.d("ensureConversationExists: inserted new conversation $conversationId")
        }
    }

    override fun updateJoinInfo(
        conversationId: String, userDid: String, joinMethod: String, joinEpoch: ULong,
    ) = runBlocking {
        conversationDao.updateEpoch(conversationId, joinEpoch.toLong(), Date())
    }

    override fun getConversation(userDid: String, conversationId: String): FfiConversationView? =
        runBlocking {
            conversationDao.getConversation(conversationId)?.toFfiView(memberDao)
        }

    override fun listConversations(userDid: String): List<FfiConversationView> = runBlocking {
        conversationDao.getAllConversationsList(userDid).map { it.toFfiView(memberDao) }
    }

    override fun deleteConversations(userDid: String, ids: List<String>) = runBlocking {
        ids.forEach { conversationDao.deleteConversationById(it) }
    }

    override fun setConversationState(conversationId: String, state: String) {
        Timber.d("Conversation $conversationId state → $state")
    }

    override fun markNeedsRejoin(conversationId: String) = runBlocking {
        conversationDao.markNeedsRejoin(conversationId, true)
    }

    override fun needsRejoin(conversationId: String): Boolean = runBlocking {
        conversationDao.getConversation(conversationId)?.needsRejoin ?: false
    }

    override fun clearRejoinFlag(conversationId: String) = runBlocking {
        conversationDao.markHealthy(conversationId)
    }

    override fun storeMessage(message: FfiMessage) = runBlocking {
        messageDao.insertMessage(
            MessageEntity(
                messageID = message.id,
                currentUserDID = sessionManager.getSession()?.did ?: "",
                conversationID = message.conversationId,
                senderDID = message.senderDid,
                plaintext = message.text,
                contentType = "text",
                sentAt = Date(),
                epoch = message.epoch.toLong(),
                sequenceNumber = message.sequenceNumber.toLong(),
                isSent = message.isOwn,
                isDelivered = true,
            )
        )
        conversationDao.updateLastMessageAt(message.conversationId, Date(), Date())
    }

    override fun getMessages(
        conversationId: String, limit: UInt, beforeSequence: ULong?,
    ): List<FfiMessage> = runBlocking {
        messageDao.getMessagesPaged(conversationId, limit.toInt(), 0)
            .map { it.toFfiMessage() }
    }

    override fun messageExists(messageId: String): Boolean = runBlocking {
        messageDao.messageExists(messageId)
    }

    override fun getSyncCursor(userDid: String): FfiSyncCursor =
        FfiSyncCursor(conversationsCursor = null, messagesCursor = null)

    override fun setSyncCursor(userDid: String, cursor: FfiSyncCursor) {
        // Persisted via conversation lastSyncedSeq, not a global cursor
    }

    override fun setGroupState(state: FfiGroupState) = runBlocking {
        val existing = conversationDao.getConversation(state.conversationId)
        if (existing != null) {
            conversationDao.updateEpoch(state.conversationId, state.epoch.toLong(), Date())
        }
    }

    override fun getGroupState(groupId: String): FfiGroupState? = runBlocking {
        conversationDao.getConversationByGroupId(groupId.toByteArray())?.let { conv ->
            FfiGroupState(
                groupId = groupId,
                conversationId = conv.conversationID,
                epoch = conv.epoch.toULong(),
                members = memberDao.getActiveMembersList(conv.conversationID).map { it.did },
            )
        }
    }

    override fun deleteGroupState(groupId: String) = runBlocking {
        conversationDao.getConversationByGroupId(groupId.toByteArray())?.let {
            conversationDao.deleteConversationById(it.conversationID)
        }
        Unit
    }

    // ── OrchestratorApiCallback ─────────────────────────────────────────
    // Wired to the petrel-kotlin ATProtoClient via the blue.catbird.mlsChat
    // lexicon endpoints. The Catbird gateway (nest) auto-routes these by
    // lexicon prefix to the MLS delivery service, so no service-DID header
    // is required.

    override fun isAuthenticatedAs(did: String): Boolean =
        sessionManager.getSession()?.did == did

    override fun currentDid(): String? = sessionManager.getSession()?.did

    override fun getConversations(limit: UInt, cursor: String?): FfiConversationListPage = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.getConvos(
            BlueCatbirdMlsChatGetConvosParameters(
                limit = limit.toInt(),
                cursor = cursor,
                filter = "all",
                countOnly = false,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getConvos failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiConversationListPage(conversations = emptyList(), cursor = null)
        }

        // Enrich with profile data (handles, display names, avatars) for the
        // participant members. We only care about the *other* members for the
        // conversation list avatar — skip the current user's DID.
        val myDid = currentDid()
        val uniqueUserDids = output.conversations
            .flatMap { it.members.map { m -> m.userDid.toString() } }
            .filter { it != myDid }
            .distinct()
        val profiles = fetchProfiles(uniqueUserDids)

        // Persist or update conversations in the DB, including the other
        // party's avatar URL and a reasonable title (the other party's
        // handle for 1:1, or the metadata name for group chats).
        output.conversations.forEach { convo ->
            upsertConversationFromServer(convo, profiles, myDid)
        }

        val ffiConvos = output.conversations.map { it.toFfiView(profiles, myDid) }
        FfiConversationListPage(conversations = ffiConvos, cursor = output.cursor)
    }

    override fun createConversation(
        groupId: String, initialMembers: List<String>?,
        metadataName: String?, metadataDescription: String?,
        commitData: ByteArray?, welcomeData: ByteArray?,
    ): FfiCreateConversationResult = runBlocking {
        val input = BlueCatbirdMlsChatCreateConvoInput(
            groupId = groupId,
            cipherSuite = DEFAULT_CIPHER_SUITE,
            initialMembers = initialMembers?.map { DID.parse(it) },
            welcomeMessage = welcomeData?.let { Bytes(it) },
            keyPackageHashes = null,
            metadata = if (metadataName != null || metadataDescription != null) {
                BlueCatbirdMlsChatCreateConvoMetadataInput(
                    name = metadataName,
                    description = metadataDescription,
                )
            } else null,
            invite = null,
            currentEpoch = null,
        )
        val response = atProtoClient.blue.catbird.mlschat.createConvo(input)
        val output = response.data
        if (output == null) {
            Timber.e("createConvo failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiCreateConversationResult(
                conversation = FfiConversationView(
                    groupId = groupId, conversationId = "", epoch = 0uL,
                    members = emptyList(), name = metadataName, description = metadataDescription,
                    avatarUrl = null, createdAt = null, updatedAt = null,
                ),
                commitData = null,
                welcomeData = null,
            )
        }
        val myDid = currentDid()
        val uniqueUserDids = output.convo.members.map { it.userDid.toString() }.filter { it != myDid }.distinct()
        val profiles = fetchProfiles(uniqueUserDids)
        upsertConversationFromServer(output.convo, profiles, myDid)

        FfiCreateConversationResult(
            conversation = output.convo.toFfiView(profiles, myDid),
            commitData = commitData,
            welcomeData = welcomeData,
        )
    }

    override fun leaveConversation(convoId: String) = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.leaveConvo(
            BlueCatbirdMlsChatLeaveConvoInput(
                convoId = convoId,
                targetDid = null,
                commit = null,
            )
        )
        if (response.data == null) {
            Timber.e("leaveConvo failed: HTTP ${response.responseCode} body=${response.errorBody}")
        }
        Unit
    }

    override fun addMembers(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
    ): FfiAddMembersResult = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.commitGroupChange(
            BlueCatbirdMlsChatCommitGroupChangeInput(
                convoId = convoId,
                action = "addMembers",
                memberDids = memberDids.map { DID.parse(it) },
                commit = Bytes(commitData),
                welcome = welcomeData?.let { Bytes(it) },
                groupInfo = null,
                keyPackageHashes = null,
                deviceId = null,
                pendingAdditionId = null,
                idempotencyKey = UUID.randomUUID().toString(),
                confirmationTag = null,
            )
        )
        val out = response.data
        if (out == null) {
            Timber.e("commitGroupChange(addMembers) failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiAddMembersResult(success = false, newEpoch = 0uL)
        }
        FfiAddMembersResult(
            success = out.success,
            newEpoch = out.newEpoch?.toULong() ?: 0uL,
        )
    }

    override fun removeMembers(
        convoId: String, memberDids: List<String>, commitData: ByteArray,
    ) = runBlocking {
        // Remove is handled through leaveConvo with targetDid per member. The
        // server consolidates remove semantics there.
        memberDids.forEach { memberDid ->
            val response = atProtoClient.blue.catbird.mlschat.leaveConvo(
                BlueCatbirdMlsChatLeaveConvoInput(
                    convoId = convoId,
                    targetDid = DID.parse(memberDid),
                    commit = Bytes(commitData),
                )
            )
            if (response.data == null) {
                Timber.e("leaveConvo(remove $memberDid) failed: HTTP ${response.responseCode}")
            }
        }
        Unit
    }

    override fun sendMessage(convoId: String, ciphertext: ByteArray, epoch: ULong) = runBlocking {
        val msgId = UUID.randomUUID().toString()
        val paddedSize = nextPaddedSize(ciphertext.size)
        val response = atProtoClient.blue.catbird.mlschat.sendMessage(
            BlueCatbirdMlsChatSendMessageInput(
                convoId = convoId,
                msgId = msgId,
                ciphertext = Bytes(ciphertext),
                epoch = epoch.toInt(),
                paddedSize = paddedSize,
                delivery = "persistent",
                action = null,
                reactionEmoji = null,
                targetMessageId = null,
                confirmationTag = null,
            )
        )
        if (response.data == null) {
            Timber.e("sendMessage failed: HTTP ${response.responseCode} body=${response.errorBody}")
        }
        Unit
    }

    override fun getMessages(convoId: String, cursor: String?, limit: UInt): FfiMessagesPage = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.getMessages(
            BlueCatbirdMlsChatGetMessagesParameters(
                convoId = convoId,
                limit = limit.toInt(),
                sinceSeq = cursor?.toIntOrNull(),
                type = "all",
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getMessages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiMessagesPage(envelopes = emptyList(), cursor = null)
        }
        val envelopes = output.messages.map { msg ->
            FfiIncomingEnvelope(
                conversationId = msg.convoId,
                senderDid = "", // unknown until MLS decrypt
                ciphertext = msg.ciphertext.data,
                timestamp = msg.createdAt.toString(),
                serverMessageId = msg.id,
            )
        }
        FfiMessagesPage(envelopes = envelopes, cursor = output.lastSeq?.toString())
    }

    override fun publishKeyPackage(
        keyPackage: ByteArray, cipherSuite: String, expiresAt: String,
    ) = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(
                action = "publish",
                keyPackages = listOf(
                    BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem(
                        keyPackage = Bytes(keyPackage),
                        cipherSuite = cipherSuite,
                        expires = ATProtocolDate(expiresAt),
                    )
                ),
                localHashes = null,
                deviceId = null,
            )
        )
        if (response.data == null) {
            Timber.e("publishKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
        }
        Unit
    }

    override fun getKeyPackages(dids: List<String>): List<FfiKeyPackageRef> = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.getKeyPackages(
            BlueCatbirdMlsChatGetKeyPackagesParameters(
                dids = dids.map { DID.parse(it) },
                cipherSuite = null,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("getKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking emptyList()
        }
        output.keyPackages.map { kp ->
            FfiKeyPackageRef(
                did = kp.did.toString(),
                keyPackageData = kp.keyPackage.data,
                hash = kp.keyPackageHash,
                cipherSuite = kp.cipherSuite,
            )
        }
    }

    override fun getKeyPackageStats(): FfiKeyPackageStats = runBlocking {
        // Read-only query: use getKeyPackageStatus to avoid the side
        // effects of publishKeyPackages(sync), which would delete any
        // key packages missing from a caller-supplied localHashes list.
        val response = atProtoClient.blue.catbird.mlschat.getKeyPackageStatus(
            BlueCatbirdMlsChatGetKeyPackageStatusParameters(
                did = null,
                cipherSuite = null,
                include = "stats",
                limit = null,
                cursor = null,
            )
        )
        val stats = response.data?.stats
        if (stats == null) {
            Timber.w("getKeyPackageStatus failed: HTTP ${response.responseCode}")
            return@runBlocking FfiKeyPackageStats(available = 0u, total = 0u)
        }
        FfiKeyPackageStats(
            available = stats.totalAvailable.toUInt(),
            total = (stats.totalAvailable + stats.totalConsumed).toUInt(),
        )
    }

    override fun syncKeyPackages(
        localHashes: List<String>, deviceId: String,
    ): FfiKeyPackageSyncResult = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(
                action = "sync",
                keyPackages = null,
                localHashes = localHashes,
                deviceId = deviceId,
            )
        )
        val output = response.data
        if (output == null) {
            Timber.e("syncKeyPackages failed: HTTP ${response.responseCode} body=${response.errorBody}")
            return@runBlocking FfiKeyPackageSyncResult(orphanedCount = 0u, deletedCount = 0u)
        }
        val syncResult = output.syncResult
        FfiKeyPackageSyncResult(
            orphanedCount = (syncResult?.orphanedCount ?: 0).toUInt(),
            deletedCount = (syncResult?.deletedCount ?: 0).toUInt(),
        )
    }

    override fun registerDevice(
        deviceUuid: String, deviceName: String, mlsDid: String,
        signatureKey: ByteArray, keyPackages: List<ByteArray>,
    ): FfiDeviceInfo = runBlocking {
        // Key packages come from the orchestrator already serialized with
        // default cipher suite and a 90-day expiry.
        val expiresAt = ATProtocolDate(nowIsoPlusDays(90))
        val response = atProtoClient.blue.catbird.mlschat.registerDevice(
            BlueCatbirdMlsChatRegisterDeviceInput(
                deviceName = deviceName,
                deviceUUID = deviceUuid,
                keyPackages = keyPackages.map { kp ->
                    BlueCatbirdMlsChatRegisterDeviceKeyPackageItem(
                        keyPackage = Bytes(kp),
                        cipherSuite = DEFAULT_CIPHER_SUITE,
                        expires = expiresAt,
                    )
                },
                signaturePublicKey = Bytes(signatureKey),
                pushToken = null,
            )
        )
        val output = response.data
        if (output == null) {
            val code = response.responseCode
            Timber.e("registerDevice failed: HTTP $code body=${response.errorBody}")
            if (code == 429) {
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.")
            }
            return@runBlocking FfiDeviceInfo(
                deviceId = "", mlsDid = mlsDid, deviceUuid = deviceUuid, createdAt = null,
            )
        }
        // Persist the server-assigned identifiers for subsequent calls.
        val userDid = currentDid()
        if (userDid != null) {
            credentialStore.storeDeviceUuid(userDid, deviceUuid)
            credentialStore.storeMlsDid(userDid, output.mlsDid)
            credentialStore.storeSigningKey(userDid, signatureKey)
        }
        FfiDeviceInfo(
            deviceId = output.deviceId,
            mlsDid = output.mlsDid,
            deviceUuid = deviceUuid,
            createdAt = null,
        )
    }

    override fun listDevices(): List<FfiDeviceInfo> = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.listDevices(
            BlueCatbirdMlsChatListDevicesParameters(deviceId = null)
        )
        val output = response.data
        if (output == null) {
            Timber.e("listDevices failed: HTTP ${response.responseCode}")
            return@runBlocking emptyList()
        }
        output.devices.map { dev ->
            FfiDeviceInfo(
                deviceId = dev.deviceId,
                mlsDid = dev.credentialDid,
                deviceUuid = dev.deviceUUID ?: "",
                createdAt = dev.registeredAt.toString(),
            )
        }
    }

    override fun removeDevice(deviceId: String) = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.removeDevice(
            BlueCatbirdMlsChatRemoveDeviceInput(deviceId = deviceId)
        )
        if (response.data == null) {
            Timber.e("removeDevice failed: HTTP ${response.responseCode}")
        }
        Unit
    }

    override fun publishGroupInfo(convoId: String, groupInfo: ByteArray) = runBlocking {
        // Piggyback onto commitGroupChange with the processExternalCommit
        // action when the orchestrator wants to post a new GroupInfo blob.
        val response = atProtoClient.blue.catbird.mlschat.commitGroupChange(
            BlueCatbirdMlsChatCommitGroupChangeInput(
                convoId = convoId,
                action = "refreshGroupInfo",
                memberDids = null,
                commit = null,
                welcome = null,
                groupInfo = Bytes(groupInfo),
                keyPackageHashes = null,
                deviceId = null,
                pendingAdditionId = null,
                idempotencyKey = null,
                confirmationTag = null,
            )
        )
        if (response.data == null) {
            Timber.e("publishGroupInfo failed: HTTP ${response.responseCode}")
        }
        Unit
    }

    override fun getGroupInfo(convoId: String): ByteArray = runBlocking {
        val response = atProtoClient.blue.catbird.mlschat.getGroupState(
            BlueCatbirdMlsChatGetGroupStateParameters(
                convoId = convoId,
                include = "groupInfo",
            )
        )
        response.data?.groupInfo?.data ?: ByteArray(0)
    }

    // ── OrchestratorCredentialCallback ──────────────────────────────────

    override fun storeSigningKey(userDid: String, keyData: ByteArray) =
        credentialStore.storeSigningKey(userDid, keyData)

    override fun getSigningKey(userDid: String): ByteArray? =
        credentialStore.getSigningKey(userDid)

    override fun deleteSigningKey(userDid: String) =
        credentialStore.deleteSigningKey(userDid)

    override fun storeMlsDid(userDid: String, mlsDid: String) =
        credentialStore.storeMlsDid(userDid, mlsDid)

    override fun getMlsDid(userDid: String): String? =
        credentialStore.getMlsDid(userDid)

    override fun storeDeviceUuid(userDid: String, uuid: String) =
        credentialStore.storeDeviceUuid(userDid, uuid)

    override fun getDeviceUuid(userDid: String): String? =
        credentialStore.getDeviceUuid(userDid)

    override fun hasCredentials(userDid: String): Boolean =
        credentialStore.hasCredentials(userDid)

    override fun clearAll(userDid: String) =
        credentialStore.clearAll(userDid)

    // ── Helpers ─────────────────────────────────────────────────────────

    private fun currentDeviceId(): String {
        val userDid = currentDid() ?: return ""
        return credentialStore.getDeviceUuid(userDid) ?: ""
    }

    private suspend fun fetchProfiles(dids: List<String>): Map<String, ResolvedProfile> {
        if (dids.isEmpty()) return emptyMap()
        // Batch into chunks of 25 (ATProto limit).
        return dids.chunked(25).flatMap { chunk ->
            runCatching {
                val resp = atProtoClient.app.bsky.actor.getProfiles(
                    AppBskyActorGetProfilesParameters(
                        actors = chunk.map { ATIdentifier.parse(it) },
                    )
                )
                resp.data?.profiles?.map { p ->
                    p.did.toString() to ResolvedProfile(
                        did = p.did.toString(),
                        handle = p.handle.toString(),
                        displayName = p.displayName,
                        avatarUrl = p.avatar?.toString(),
                    )
                }.orEmpty()
            }.onFailure {
                Timber.w(it, "getProfiles chunk failed (${chunk.size} dids)")
            }.getOrDefault(emptyList())
        }.toMap()
    }

    private suspend fun upsertConversationFromServer(
        convo: com.atproto.generated.BlueCatbirdMlsChatDefsConvoView,
        profiles: Map<String, ResolvedProfile>,
        myDid: String?,
    ) {
        val otherMember = convo.members.firstOrNull { it.userDid.toString() != myDid }
        val otherProfile = otherMember?.let { profiles[it.userDid.toString()] }
        val resolvedTitle = convo.metadata?.name
            ?: otherProfile?.displayName?.takeIf { it.isNotBlank() }
            ?: otherProfile?.handle
            ?: "Conversation"
        val avatarUrl = otherProfile?.avatarUrl
        val lastMessageAt = convo.lastMessageAt?.toString()?.toEpochMillisOrNull()?.let { Date(it) }

        val existing = conversationDao.getConversation(convo.conversationId)
        val userDid = myDid ?: sessionManager.getSession()?.did ?: return
        val groupIdBytes = hexToBytes(convo.groupId) ?: convo.groupId.toByteArray()

        if (existing == null) {
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = convo.conversationId,
                    currentUserDID = userDid,
                    groupId = groupIdBytes,
                    epoch = convo.epoch.toLong(),
                    title = resolvedTitle,
                    avatarURL = avatarUrl,
                    createdAt = Date(),
                    updatedAt = Date(),
                    lastMessageAt = lastMessageAt,
                    description = convo.metadata?.description,
                )
            )
        } else {
            conversationDao.updateConversationServerFields(
                conversationID = convo.conversationId,
                groupId = groupIdBytes,
                epoch = convo.epoch.toLong(),
                title = resolvedTitle,
                avatarURL = avatarUrl,
                updatedAt = Date(),
                lastMessageAt = lastMessageAt ?: existing.lastMessageAt,
                description = convo.metadata?.description,
            )
        }

        // Members
        memberDao.deleteAllMembersForConversation(convo.conversationId)
        val now = Date()
        convo.members.forEachIndexed { index, m ->
            val userDidStr = m.userDid.toString()
            val profile = profiles[userDidStr]
            memberDao.insertMember(
                MemberEntity(
                    memberID = "${convo.conversationId}:${m.did}",
                    conversationID = convo.conversationId,
                    currentUserDID = userDid,
                    did = userDidStr,
                    handle = profile?.handle,
                    displayName = profile?.displayName,
                    avatar = profile?.avatarUrl,
                    leafIndex = m.leafIndex ?: index,
                    addedAt = now,
                    updatedAt = now,
                    isActive = true,
                    role = if (m.isAdmin) "admin" else "member",
                )
            )
        }
    }

    companion object {
        private const val DEFAULT_CIPHER_SUITE =
            "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519"

        private val PADDED_SIZES = intArrayOf(512, 1024, 2048, 4096, 8192)

        private fun nextPaddedSize(size: Int): Int {
            PADDED_SIZES.firstOrNull { it >= size }?.let { return it }
            val blocks = ((size + 8191) / 8192)
            return blocks * 8192
        }

        private fun nowIsoPlusDays(days: Int): String {
            val millis = System.currentTimeMillis() + days * 86_400_000L
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            return fmt.format(Date(millis))
        }

        private fun hexToBytes(hex: String): ByteArray? {
            val cleaned = hex.trim()
            if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
            return try {
                ByteArray(cleaned.length / 2) { i ->
                    ((Character.digit(cleaned[i * 2], 16) shl 4) +
                        Character.digit(cleaned[i * 2 + 1], 16)).toByte()
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun String.toEpochMillisOrNull(): Long? = try {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .parse(this)?.time
        } catch (_: Exception) {
            null
        }
    }

}

internal data class ResolvedProfile(
    val did: String,
    val handle: String,
    val displayName: String?,
    val avatarUrl: String?,
)

// ── Extension mappers ───────────────────────────────────────────────────

private suspend fun ConversationEntity.toFfiView(memberDao: MemberDao) = FfiConversationView(
    groupId = String(groupId),
    conversationId = conversationID,
    epoch = epoch.toULong(),
    members = memberDao.getActiveMembersList(conversationID).map {
        FfiMemberView(did = it.did, role = it.role)
    },
    name = title,
    description = description,
    avatarUrl = avatarURL,
    createdAt = createdAt.time.toString(),
    updatedAt = updatedAt.time.toString(),
)

private fun com.atproto.generated.BlueCatbirdMlsChatDefsConvoView.toFfiView(
    profiles: Map<String, ResolvedProfile> = emptyMap(),
    myDid: String? = null,
): FfiConversationView {
    val otherMember = members.firstOrNull { it.userDid.toString() != myDid }
    val otherProfile = otherMember?.let { profiles[it.userDid.toString()] }
    val resolvedName = metadata?.name
        ?: otherProfile?.displayName?.takeIf { it.isNotBlank() }
        ?: otherProfile?.handle
    return FfiConversationView(
        groupId = groupId,
        conversationId = conversationId,
        epoch = epoch.toULong(),
        members = members.map { FfiMemberView(did = it.userDid.toString(), role = if (it.isAdmin) "admin" else "member") },
        name = resolvedName,
        description = metadata?.description,
        avatarUrl = otherProfile?.avatarUrl,
        createdAt = createdAt.toString(),
        updatedAt = lastMessageAt?.toString(),
    )
}

private fun MessageEntity.toFfiMessage() = FfiMessage(
    id = messageID,
    conversationId = conversationID,
    senderDid = senderDID,
    text = plaintext ?: "",
    timestamp = sentAt.time.toString(),
    epoch = epoch.toULong(),
    sequenceNumber = sequenceNumber.toULong(),
    isOwn = isSent,
    deliveryStatus = null,
    payloadJson = null,
)
