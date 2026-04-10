package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
// UniFFI types (CatbirdClientBridge, FfiMessage, etc.) are in the same package
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.util.Date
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
) : OrchestratorStorageCallback, OrchestratorApiCallback, OrchestratorCredentialCallback {

    // ── OrchestratorStorageCallback ─────────────────────────────────────

    override fun ensureConversationExists(
        userDid: String, conversationId: String, groupId: String,
    ) = runBlocking {
        if (conversationDao.getConversation(conversationId) == null) {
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
        }
    }

    override fun updateJoinInfo(
        conversationId: String, userDid: String, joinMethod: String, joinEpoch: ULong,
    ) = runBlocking {
        conversationDao.updateEpoch(conversationId, joinEpoch.toLong(), Date())
    }

    override fun getConversation(userDid: String, conversationId: String): FfiConversationView? =
        runBlocking {
            conversationDao.getConversation(conversationId)?.toFfiView()
        }

    override fun listConversations(userDid: String): List<FfiConversationView> = runBlocking {
        conversationDao.getAllConversationsList(userDid).map { it.toFfiView() }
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
    // TODO(Phase 3): Wire these to the petrel-kotlin AT Protocol client
    // via blue.catbird.mlsChat lexicon endpoints once the API layer is ready.

    override fun isAuthenticatedAs(did: String): Boolean =
        sessionManager.getSession()?.did == did

    override fun currentDid(): String? = sessionManager.getSession()?.did

    override fun getConversations(limit: UInt, cursor: String?): FfiConversationListPage {
        // TODO: call atProtoClient.blue.catbird.mlsChat.getConvos(...)
        Timber.w("getConversations stub called — API not yet wired")
        return FfiConversationListPage(conversations = emptyList(), cursor = null)
    }

    override fun createConversation(
        groupId: String, initialMembers: List<String>?,
        metadataName: String?, metadataDescription: String?,
        commitData: ByteArray?, welcomeData: ByteArray?,
    ): FfiCreateConversationResult {
        // TODO: call atProtoClient.blue.catbird.mlsChat.createConvo(...)
        Timber.w("createConversation stub called — API not yet wired")
        return FfiCreateConversationResult(
            conversation = FfiConversationView(
                groupId = groupId, conversationId = "", epoch = 0uL,
                members = emptyList(), name = metadataName, description = metadataDescription,
                avatarUrl = null, createdAt = null, updatedAt = null,
            ),
            commitData = null,
            welcomeData = null,
        )
    }

    override fun leaveConversation(convoId: String) {
        // TODO: call atProtoClient.blue.catbird.mlsChat.leaveConvo(...)
        Timber.w("leaveConversation stub called — API not yet wired")
    }

    override fun addMembers(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
    ): FfiAddMembersResult {
        // TODO: call atProtoClient.blue.catbird.mlsChat.commitGroupChange(...)
        Timber.w("addMembers stub called — API not yet wired")
        return FfiAddMembersResult(success = false, newEpoch = 0uL)
    }

    override fun removeMembers(
        convoId: String, memberDids: List<String>, commitData: ByteArray,
    ) {
        // TODO: call atProtoClient.blue.catbird.mlsChat.commitGroupChange(...)
        Timber.w("removeMembers stub called — API not yet wired")
    }

    override fun sendMessage(convoId: String, ciphertext: ByteArray, epoch: ULong) {
        // TODO: call atProtoClient.blue.catbird.mlsChat.sendMessage(...)
        Timber.w("sendMessage stub called — API not yet wired")
    }

    override fun getMessages(convoId: String, cursor: String?, limit: UInt): FfiMessagesPage {
        // TODO: call atProtoClient.blue.catbird.mlsChat.getMessages(...)
        Timber.w("getMessages (API) stub called — API not yet wired")
        return FfiMessagesPage(envelopes = emptyList(), cursor = null)
    }

    override fun publishKeyPackage(keyPackage: ByteArray, cipherSuite: String, expiresAt: String) {
        // TODO: call atProtoClient.blue.catbird.mlsChat.publishKeyPackages(...)
        Timber.w("publishKeyPackage stub called — API not yet wired")
    }

    override fun getKeyPackages(dids: List<String>): List<FfiKeyPackageRef> {
        // TODO: call atProtoClient.blue.catbird.mlsChat.getKeyPackages(...)
        Timber.w("getKeyPackages stub called — API not yet wired")
        return emptyList()
    }

    override fun getKeyPackageStats(): FfiKeyPackageStats {
        // TODO: call atProtoClient.blue.catbird.mlsChat.getKeyPackageStatus()
        Timber.w("getKeyPackageStats stub called — API not yet wired")
        return FfiKeyPackageStats(available = 0u, total = 0u)
    }

    override fun syncKeyPackages(
        localHashes: List<String>, deviceId: String,
    ): FfiKeyPackageSyncResult {
        // TODO: call atProtoClient.blue.catbird.mlsChat.syncKeyPackages(...)
        Timber.w("syncKeyPackages stub called — API not yet wired")
        return FfiKeyPackageSyncResult(orphanedCount = 0u, deletedCount = 0u)
    }

    override fun registerDevice(
        deviceUuid: String, deviceName: String, mlsDid: String,
        signatureKey: ByteArray, keyPackages: List<ByteArray>,
    ): FfiDeviceInfo {
        // TODO: call atProtoClient.blue.catbird.mlsChat.registerDevice(...)
        Timber.w("registerDevice stub called — API not yet wired")
        return FfiDeviceInfo(
            deviceId = "", mlsDid = mlsDid, deviceUuid = deviceUuid, createdAt = "",
        )
    }

    override fun listDevices(): List<FfiDeviceInfo> {
        // TODO: call atProtoClient.blue.catbird.mlsChat.listDevices()
        Timber.w("listDevices stub called — API not yet wired")
        return emptyList()
    }

    override fun removeDevice(deviceId: String) {
        // TODO: call atProtoClient.blue.catbird.mlsChat.removeDevice(...)
        Timber.w("removeDevice stub called — API not yet wired")
    }

    override fun publishGroupInfo(convoId: String, groupInfo: ByteArray) {
        // TODO: call atProtoClient.blue.catbird.mlsChat.commitGroupChange(...)
        Timber.w("publishGroupInfo stub called — API not yet wired")
    }

    override fun getGroupInfo(convoId: String): ByteArray {
        // TODO: call atProtoClient.blue.catbird.mlsChat.getGroupState(...)
        Timber.w("getGroupInfo stub called — API not yet wired")
        return ByteArray(0)
    }

    // ── OrchestratorCredentialCallback ──────────────────────────────────
    // TODO(Phase 3): Route to EncryptedSharedPreferences scoped per userDid

    override fun storeSigningKey(userDid: String, keyData: ByteArray) {
        Timber.d("storeSigningKey for ${userDid.take(16)}...")
        // TODO: store in EncryptedSharedPreferences
    }

    override fun getSigningKey(userDid: String): ByteArray? = null

    override fun deleteSigningKey(userDid: String) {}

    override fun storeMlsDid(userDid: String, mlsDid: String) {
        // TODO: store in EncryptedSharedPreferences
    }

    override fun getMlsDid(userDid: String): String? = null

    override fun storeDeviceUuid(userDid: String, uuid: String) {
        // TODO: store in EncryptedSharedPreferences
    }

    override fun getDeviceUuid(userDid: String): String? = null

    override fun hasCredentials(userDid: String): Boolean = false

    override fun clearAll(userDid: String) {}
}

// ── Extension mappers ───────────────────────────────────────────────────

private fun ConversationEntity.toFfiView() = FfiConversationView(
    groupId = String(groupId),
    conversationId = conversationID,
    epoch = epoch.toULong(),
    members = emptyList(), // populated separately by orchestrator
    name = title,
    description = description,
    avatarUrl = avatarURL,
    createdAt = createdAt.time.toString(),
    updatedAt = updatedAt.time.toString(),
)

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
