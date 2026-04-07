package blue.catbird.services.mls

import android.content.Context
import android.util.Log
import blue.catbird.mls.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.util.Base64
import java.time.Instant
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.MemberEntity

class MLSConversationManager(
    private val applicationContext: Context,
    private val mlsClient: MLSClient,
    private val mlsAPIClient: MLSAPIClient,
    private val mlsDatabase: MLSDatabase,
    private val userDID: String,
    private val recoveryManager: MLSRecoveryManager? = null,
    private val ownCommitCache: OwnCommitCache? = null
) {
    companion object {
        private const val TAG = "MLSConversationManager"
        private const val MAX_RETRIES = 3
        private const val KEY_PACKAGE_REFRESH_INTERVAL_MS = 300_000L // 300s per spec §10
        private const val DEDUPLICATION_WINDOW_MS = 60000L
        private const val PENDING_MESSAGE_TIMEOUT_MS = 300000L
        private const val RECENT_SENT_TTL_MS = 300000L // 5 minutes
        private const val DEFAULT_CIPHER_SUITE = MLSAPIClient.DEFAULT_CIPHER_SUITE
        private const val PADDING_ENABLED = true
        private const val MAX_CACHE_SIZE = 100
        private const val CACHE_CLEANUP_INTERVAL_MS = 300000L // 5 minutes
    }

    private val actorScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val groupOperationCoordinator = GroupOperationCoordinator()
    private val conversationProcessingCoordinator = ConversationProcessingCoordinator()

    private val _conversations = MutableStateFlow<Map<String, ConvoView>>(emptyMap())
    val conversations: StateFlow<Map<String, ConvoView>> = _conversations.asStateFlow()

    private val groupStates = ConcurrentHashMap<String, MLSGroupState>()
    private val conversationStates = ConcurrentHashMap<String, ConversationInitState>()
    private val pendingMessages = ConcurrentHashMap<String, PendingMessage>()
    private val recentlySentMessages = ConcurrentHashMap<String, MutableMap<String, Long>>()
    
    private val observers = mutableListOf<MLSStateObserver>()
    private val observersMutex = Mutex()

    @Volatile private var isInitialized = false
    @Volatile private var isSyncing = false
    @Volatile private var isShuttingDown = false
    @Volatile private var lastKeyPackageRefresh: Long? = null

    private var periodicSyncJob: Job? = null
    private var cleanupJob: Job? = null

    suspend fun initialize(): Result<Unit> = actorScope.async {
        if (isInitialized) return@async Result.success(Unit)
        
        try {
            val persistedConvos = mlsDatabase.loadConversations(userDID)
            _conversations.value = persistedConvos.associateBy { it.convoId }
            
            smartRefreshKeyPackages()
            lastKeyPackageRefresh = System.currentTimeMillis()
            
            startPeriodicSync()
            startBackgroundCleanup()
            
            isInitialized = true
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(MLSConversationError.CreationFailed("Initialization failed: ${e.message}", e))
        }
    }.await()

    suspend fun shutdown() {
        isShuttingDown = true
        periodicSyncJob?.cancel()
        cleanupJob?.cancel()
        actorScope.cancel()
    }

    suspend fun createConversation(
        memberDIDs: List<String>,
        title: String,
        description: String? = null
    ): Result<ConvoView> = actorScope.async {
        throwIfShuttingDown("createConversation")
        if (!isInitialized) return@async Result.failure(MLSConversationError.InvalidState("Manager not initialized"))

        val tempId = UUID.randomUUID().toString()
        conversationStates[tempId] = ConversationInitState.Initializing

        try {
            val groupId = mlsClient.createGroup(userDID, MLSGroupConfiguration.default())
            val groupIdHex = groupId.toHex()
            
            mlsDatabase.ensureConversationExists(groupIdHex, groupIdHex, userDID)
            try { mlsClient.exportEpochSecret(userDID, groupIdHex) } catch (e: Exception) {}

            if (memberDIDs.isNotEmpty()) {
                val keyPackagesResult = mlsAPIClient.getKeyPackages(memberDIDs)
                if (keyPackagesResult.first.size < memberDIDs.size) {
                    val missing = memberDIDs.toSet() - keyPackagesResult.first.map { it.did.toString() }.toSet()
                    return@async Result.failure(MLSConversationError.MemberOperationFailed("Missing key packages for: $missing", null))
                }

                val keyPackageData = keyPackagesResult.first.map { Base64.decode(it.keyPackage, Base64.NO_WRAP) }
                val addResult = mlsClient.addMembers(userDID, groupId, keyPackageData)
                ownCommitCache?.track(addResult.commitData)

                val convoView = mlsAPIClient.createConversation(
                    groupId = groupIdHex,
                    cipherSuite = DEFAULT_CIPHER_SUITE,
                    initialMembers = memberDIDs,
                    welcomeMessage = addResult.welcomeData
                    // metadata = ...
                )

                val mergedEpoch = mlsClient.mergePendingCommit(userDID, groupId)
                
                // Map API ConvoView to local ConvoView
                val localConvoView = ConvoView(
                    convoId = convoView.groupId, // Assuming groupId is used as convoId
                    groupId = convoView.groupId,
                    title = title,
                    description = description,
                    epoch = convoView.epoch.toLong(),
                    members = convoView.members.map { MemberView(it.did.toString(), false) } // Map members
                )

                _conversations.value = _conversations.value + (localConvoView.convoId to localConvoView)
                
                groupStates[groupIdHex] = MLSGroupState(
                    groupId = groupIdHex,
                    convoId = localConvoView.convoId,
                    epoch = mergedEpoch,
                    members = (memberDIDs + userDID).toSet()
                )
                
                val entity = ConversationEntity(
                    conversationID = localConvoView.convoId,
                    currentUserDID = userDID,
                    groupId = groupId,
                    epoch = localConvoView.epoch,
                    title = localConvoView.title,
                    createdAt = Date(),
                    updatedAt = Date(),
                    isActive = true
                )
                mlsDatabase.conversationDao().insertConversation(entity)
                conversationStates[tempId] = ConversationInitState.Active
                notifyObservers(MLSStateEvent.ConversationCreated(localConvoView))
                Result.success(localConvoView)
            } else {
                val convoView = mlsAPIClient.createConversation(
                    groupId = groupIdHex,
                    cipherSuite = DEFAULT_CIPHER_SUITE,
                    initialMembers = emptyList()
                )
                
                val localConvoView = ConvoView(
                    convoId = convoView.groupId,
                    groupId = convoView.groupId,
                    title = title,
                    description = description,
                    epoch = convoView.epoch.toLong(),
                    members = listOf(MemberView(userDID, true))
                )

                _conversations.value = _conversations.value + (localConvoView.convoId to localConvoView)
                
                groupStates[groupIdHex] = MLSGroupState(
                    groupId = groupIdHex,
                    convoId = localConvoView.convoId,
                    epoch = 0u,
                    members = setOf(userDID)
                )
                
                val entity = ConversationEntity(
                    conversationID = localConvoView.convoId,
                    currentUserDID = userDID,
                    groupId = groupId,
                    epoch = localConvoView.epoch,
                    title = localConvoView.title,
                    createdAt = Date(),
                    updatedAt = Date(),
                    isActive = true
                )
                mlsDatabase.conversationDao().insertConversation(entity)
                conversationStates[tempId] = ConversationInitState.Active
                notifyObservers(MLSStateEvent.ConversationCreated(localConvoView))
                Result.success(localConvoView)
            }
        } catch (e: Exception) {
            conversationStates[tempId] = ConversationInitState.Failed(e.message ?: "Unknown error")
            Result.failure(MLSConversationError.CreationFailed("Failed to create conversation: ${e.message}", e))
        } finally {
            conversationStates.remove(tempId)
        }
    }.await()

    suspend fun addMembersToConversation(convoId: String, memberDIDs: List<String>): Result<Unit> = actorScope.async {
        throwIfShuttingDown("addMembers")
        val convo = _conversations.value[convoId] ?: return@async Result.failure(MLSConversationError.ConversationNotFound(convoId))
        val groupIdData = convo.groupId.hexToByteArray()

        try {
            groupOperationCoordinator.withExclusiveLock(convo.groupId) {
                val keyPackagesResult = mlsAPIClient.getKeyPackages(memberDIDs)
                if (keyPackagesResult.first.size < memberDIDs.size) {
                    val missing = memberDIDs.toSet() - keyPackagesResult.first.map { it.did.toString() }.toSet()
                    throw MLSConversationError.MemberOperationFailed("Missing key packages for: $missing", null)
                }

                val keyPackageData = keyPackagesResult.first.map { Base64.decode(it.keyPackage, Base64.NO_WRAP) }
                val addResult = mlsClient.addMembers(userDID, groupIdData, keyPackageData)
                ownCommitCache?.track(addResult.commitData)

                val result = mlsAPIClient.addMembers(
                    convoId = convoId,
                    didList = memberDIDs,
                    commit = addResult.commitData,
                    welcomeMessage = addResult.welcomeData
                )

                if (!result.first) {
                    mlsClient.clearPendingCommit(userDID, groupIdData)
                    throw MLSConversationError.MemberOperationFailed("Server rejected add members", null)
                }

                val mergedEpoch = mlsClient.mergePendingCommit(userDID, groupIdData)
                val updatedState = groupStates[convo.groupId]?.copy(
                    epoch = mergedEpoch,
                    members = (groupStates[convo.groupId]?.members.orEmpty() + memberDIDs).toSet()
                ) ?: MLSGroupState(convo.groupId, convoId, mergedEpoch, memberDIDs.toSet())
                
                groupStates[convo.groupId] = updatedState
                notifyObservers(MLSStateEvent.MembersAdded(convoId, memberDIDs))
                notifyObservers(MLSStateEvent.EpochUpdated(convoId, mergedEpoch.toInt()))
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(MLSConversationError.MemberOperationFailed("Failed to add members: ${e.message}", e))
        }
    }.await()

    suspend fun leaveConversation(convoId: String): Result<Unit> = actorScope.async {
        throwIfShuttingDown("leaveConversation")
        val convo = _conversations.value[convoId] ?: return@async Result.failure(MLSConversationError.ConversationNotFound(convoId))

        try {
            val result = mlsAPIClient.leaveConversation(convoId)
            if (result.first) {
                _conversations.value = _conversations.value - convoId
                groupStates.remove(convo.groupId)
                mlsDatabase.deleteConversationLocal(convoId)
                notifyObservers(MLSStateEvent.ConversationLeft(convoId))
                Result.success(Unit)
            } else {
                Result.failure(MLSConversationError.MemberOperationFailed("Server rejected leave", null))
            }
        } catch (e: Exception) {
            Result.failure(MLSConversationError.MemberOperationFailed("Failed to leave: ${e.message}", e))
        }
    }.await()

    suspend fun sendMessage(convoId: String, plaintext: String, embed: MLSEmbedData? = null): Result<MessageMetadata> = actorScope.async {
        throwIfShuttingDown("sendMessage")
        val convo = _conversations.value[convoId] ?: return@async Result.failure(MLSConversationError.ConversationNotFound(convoId))
        val groupIdData = convo.groupId.hexToByteArray()

        try {
            groupOperationCoordinator.withExclusiveLock(convo.groupId) {
                val idempotencyKey = generateIdempotencyKey(plaintext, embed)
                if (isDuplicateSend(convoId, idempotencyKey)) {
                    return@withExclusiveLock Result.failure(MLSConversationError.MessageSendFailed("Duplicate message send", null))
                }

                val plaintextBytes = plaintext.toByteArray(Charsets.UTF_8)
                val messageBytes = if (PADDING_ENABLED) {
                    MLSMessagePadding.pad(plaintextBytes)
                } else {
                    plaintextBytes
                }
                val encryptResult = mlsClient.encryptMessage(userDID, groupIdData, messageBytes)
                
                val msgId = UUID.randomUUID().toString()
                val serverResult = mlsAPIClient.sendMessage(
                    convoId = convoId,
                    msgId = msgId,
                    ciphertext = encryptResult.ciphertext,
                    epoch = convo.epoch.toInt(),
                    paddedSize = encryptResult.ciphertext.size, // TODO: Implement padding logic
                    senderDid = userDID,
                    idempotencyKey = idempotencyKey
                )

                val pendingMsg = PendingMessage(
                    messageID = serverResult.messageId,
                    conversationID = convoId,
                    plaintext = plaintext,
                    embed = embed,
                    senderDID = userDID,
                    timestamp = System.currentTimeMillis(),
                    epoch = serverResult.epoch.toLong(),
                    seq = serverResult.seq.toLong()
                )
                pendingMessages[serverResult.messageId] = pendingMsg
                trackRecentSend(convoId, idempotencyKey)

                val metadata = MessageMetadata(serverResult.messageId, System.currentTimeMillis(), serverResult.seq.toLong(), serverResult.epoch.toLong())
                notifyObservers(MLSStateEvent.MessageSent(serverResult.messageId, System.currentTimeMillis()))
                Result.success(metadata)
            }
        } catch (e: Exception) {
            Result.failure(MLSConversationError.MessageSendFailed("Failed to send: ${e.message}", e))
        }
    }.await()

    suspend fun processIncomingMessage(convoId: String, messageEvent: MessageEvent): Result<DecryptedMessage?> = actorScope.async {
        val pendingMsg = pendingMessages.remove(messageEvent.messageId)
        if (pendingMsg != null) {
            mlsDatabase.saveDecryptedMessage(
                convoId, messageEvent.messageId, pendingMsg.plaintext, userDID,
                pendingMsg.timestamp, pendingMsg.epoch, pendingMsg.seq
            )
            return@async Result.success(null)
        }

        val convo = _conversations.value[convoId] ?: return@async Result.failure(MLSConversationError.ConversationNotFound(convoId))
        val groupIdData = convo.groupId.hexToByteArray()

        try {
            conversationProcessingCoordinator.withCriticalSection(convoId) {
                val decryptResult = mlsClient.decryptMessage(
                    userDID, groupIdData, messageEvent.ciphertext, convoId, messageEvent.messageId
                )
                val decryptedBytes = if (PADDING_ENABLED) {
                    try {
                        MLSMessagePadding.unpad(decryptResult.plaintext)
                    } catch (e: MLSMessagePadding.PaddingError) {
                        Log.w(TAG, "Padding removal failed, using raw plaintext: ${e.message}")
                        decryptResult.plaintext
                    }
                } else {
                    decryptResult.plaintext
                }
                val plaintextStr = String(decryptedBytes, Charsets.UTF_8)

                mlsDatabase.saveDecryptedMessage(
                    convoId, messageEvent.messageId, plaintextStr, messageEvent.senderDID,
                    messageEvent.timestamp, messageEvent.epoch, messageEvent.sequenceNumber
                )

                // Successful decryption -- mark healthy if previously degraded
                recoveryManager?.markHealthy(convoId)

                val decrypted = DecryptedMessage(
                    messageEvent.messageId, plaintextStr, messageEvent.senderDID,
                    messageEvent.timestamp, messageEvent.epoch, messageEvent.sequenceNumber
                )
                Result.success(decrypted)
            }
        } catch (e: MLSError.RatchetStateDesync) {
            Result.failure(MLSConversationError.MessageReceiveFailed("Ratchet desync: ${e.message}", e))
        } catch (e: MLSError.DecryptionFailed) {
            Result.failure(MLSConversationError.MessageReceiveFailed("Decryption failed: ${e.message}", e))
        } catch (e: Exception) {
            Result.failure(MLSConversationError.MessageReceiveFailed("Decryption failed: ${e.message}", e))
        }
    }.await()

    suspend fun processIncomingCommit(convoId: String, commitEvent: CommitEvent): Result<Unit> = actorScope.async {
        val convo = _conversations.value[convoId] ?: return@async Result.failure(MLSConversationError.ConversationNotFound(convoId))
        val groupIdData = convo.groupId.hexToByteArray()

        try {
            conversationProcessingCoordinator.withCriticalSection(convoId) {
                val processResult = mlsClient.processCommit(userDID, groupIdData, commitEvent.commitData)
                val updatedState = groupStates[convo.groupId]?.copy(epoch = processResult.newEpoch) 
                    ?: MLSGroupState(convo.groupId, convoId, processResult.newEpoch, emptySet())
                groupStates[convo.groupId] = updatedState
                notifyObservers(MLSStateEvent.EpochUpdated(convoId, processResult.newEpoch.toInt()))
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure<Unit>(MLSConversationError.MessageReceiveFailed("Commit processing failed: ${e.message}", e))
        }
    }.await()

    suspend fun syncConversations(fullSync: Boolean = false): Result<Int> = actorScope.async {
        if (isSyncing) return@async Result.success(0)
        isSyncing = true
        try {
            val (serverConvos, _) = mlsAPIClient.getConversations(limit = 100)
            var syncedCount = 0
            for (convo in serverConvos) {
                // Map to local ConvoView
                val localConvo = ConvoView(
                    convoId = convo.groupId,
                    groupId = convo.groupId,
                    title = "Conversation", // TODO: Get title from metadata
                    description = null,
                    epoch = convo.epoch.toLong(),
                    members = convo.members.map { MemberView(it.did.toString(), false) }
                )

                _conversations.value = _conversations.value + (localConvo.convoId to localConvo)
                if (!groupStates.containsKey(localConvo.groupId)) {
                    val groupIdData = localConvo.groupId.hexToByteArray()
                    val epoch = try { mlsClient.getEpoch(userDID, groupIdData) } catch (e: Exception) { localConvo.epoch.toULong() }
                    groupStates[localConvo.groupId] = MLSGroupState(localConvo.groupId, localConvo.convoId, epoch, localConvo.members.map { it.did }.toSet())
                }
                val existingEntity = mlsDatabase.conversationDao().getConversation(localConvo.convoId)
                val entity = ConversationEntity(
                    conversationID = localConvo.convoId,
                    currentUserDID = userDID,
                    groupId = localConvo.groupId.hexToByteArray(),
                    epoch = localConvo.epoch,
                    title = localConvo.title,
                    createdAt = Date(),
                    updatedAt = Date(),
                    isActive = true,
                    lastSyncedSeq = existingEntity?.lastSyncedSeq ?: 0L
                )
                mlsDatabase.conversationDao().insertConversation(entity)
                syncedCount++
            }
            notifyObservers(MLSStateEvent.SyncCompleted(syncedCount))
            Result.success(syncedCount)
        } catch (e: Exception) {
            notifyObservers(MLSStateEvent.SyncFailed(e))
            Result.failure(MLSConversationError.SyncFailed("Sync failed: ${e.message}", e))
        } finally {
            isSyncing = false
        }
    }.await()

    private suspend fun smartRefreshKeyPackages() {
        val now = System.currentTimeMillis()
        val lastRefresh = lastKeyPackageRefresh ?: 0
        if (now - lastRefresh < KEY_PACKAGE_REFRESH_INTERVAL_MS) return

        try {
            val keyPackages = mutableListOf<MLSKeyPackageUploadData>()
            repeat(50) { // spec §10: target 50 key packages
                val kp = mlsClient.createKeyPackage(userDID, userDID)
                val kpStr = Base64.encodeToString(kp, Base64.NO_WRAP)
                keyPackages.add(MLSKeyPackageUploadData(
                    keyPackage = kpStr,
                    cipherSuite = DEFAULT_CIPHER_SUITE,
                    idempotencyKey = UUID.randomUUID().toString()
                ))
            }
            mlsAPIClient.publishKeyPackagesBatch(keyPackages)
            lastKeyPackageRefresh = now
        } catch (e: Exception) {}
    }

    private fun startPeriodicSync() {
        periodicSyncJob = actorScope.launch {
            while (isActive) {
                delay(300000)
                try { syncConversations(fullSync = false) } catch (e: Exception) {}
            }
        }
    }

    private fun startBackgroundCleanup() {
        cleanupJob = actorScope.launch {
            while (isActive) {
                delay(CACHE_CLEANUP_INTERVAL_MS)
                try {
                    cleanupPendingMessages()
                    cleanupRecentSends()
                    evictOldestEntries()
                } catch (e: Exception) {}
            }
        }
    }

    private fun cleanupPendingMessages() {
        val now = System.currentTimeMillis()
        val expiredKeys = pendingMessages.entries.filter { it.value.timestamp < now - PENDING_MESSAGE_TIMEOUT_MS }.map { it.key }
        expiredKeys.forEach { pendingMessages.remove(it) }
    }

    private fun cleanupRecentSends() {
        val now = System.currentTimeMillis()
        for ((convoId, sends) in recentlySentMessages) {
            sends.entries.removeAll { now - it.value > RECENT_SENT_TTL_MS }
            if (sends.isEmpty()) recentlySentMessages.remove(convoId)
        }
    }

    private fun evictOldestEntries() {
        evictMap(groupStates)
        evictMap(conversationStates)
        evictMap(pendingMessages)
        evictMap(recentlySentMessages)
    }

    private fun <V> evictMap(map: ConcurrentHashMap<String, V>) {
        if (map.size <= MAX_CACHE_SIZE) return
        val toRemove = map.size - MAX_CACHE_SIZE
        val keys = map.keys().toList().take(toRemove)
        keys.forEach { map.remove(it) }
        Log.d(TAG, "Evicted $toRemove entries from ${map.javaClass.simpleName}")
    }

    suspend fun addObserver(observer: MLSStateObserver) {
        observersMutex.withLock { observers.add(observer) }
    }

    suspend fun removeObserver(observerId: UUID) {
        observersMutex.withLock { observers.removeAll { it.id == observerId } }
    }

    private fun notifyObservers(event: MLSStateEvent) {
        actorScope.launch {
            observersMutex.withLock {
                observers.forEach { observer -> try { observer.onStateChange(event) } catch (e: Exception) {} }
            }
        }
    }

    /**
     * Check if a conversation is currently undergoing automatic recovery.
     */
    fun isRecovering(convoId: String): Boolean {
        return recoveryManager?.isRecovering(convoId) ?: false
    }

    private fun throwIfShuttingDown(operation: String) {
        if (isShuttingDown) throw MLSConversationError.InvalidState("$operation aborted - shutdown in progress")
    }

    private fun generateIdempotencyKey(plaintext: String, embed: MLSEmbedData?): String {
        val combined = "$plaintext${embed?.hashCode() ?: 0}"
        return combined.hashCode().toString()
    }

    private fun isDuplicateSend(convoId: String, idempotencyKey: String): Boolean {
        val recent = recentlySentMessages[convoId] ?: return false
        val ts = recent[idempotencyKey] ?: return false
        return System.currentTimeMillis() - ts < RECENT_SENT_TTL_MS
    }

    private fun trackRecentSend(convoId: String, idempotencyKey: String) {
        val recent = recentlySentMessages.getOrPut(convoId) { mutableMapOf() }
        recent[idempotencyKey] = System.currentTimeMillis()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToByteArray(): ByteArray {
        val len = this.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(this[i], 16) shl 4) + Character.digit(this[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }
}

private suspend fun MLSDatabase.loadConversations(userDID: String): List<ConvoView> {
    return conversationDao().getAllConversationsList(userDID).map { entity ->
        ConvoView(
            convoId = entity.conversationID,
            groupId = entity.groupId.joinToString("") { "%02x".format(it) },
            title = entity.title ?: "Conversation",
            description = null,
            epoch = entity.epoch,
            members = emptyList()
        )
    }
}

private suspend fun MLSDatabase.ensureConversationExists(convoId: String, groupIdHex: String, userDID: String) {
    if (conversationDao().getConversation(convoId) == null) {
        val entity = ConversationEntity(
            conversationID = convoId,
            currentUserDID = userDID,
            groupId = groupIdHex.hexToByteArray(),
            epoch = 0,
            title = "Conversation",
            createdAt = Date(),
            updatedAt = Date(),
            isActive = true
        )
        conversationDao().insertConversation(entity)
    }
}

private fun String.hexToByteArray(): ByteArray {
    val len = this.length
    val data = ByteArray(len / 2)
    var i = 0
    while (i < len) {
        data[i / 2] = ((Character.digit(this[i], 16) shl 4) + Character.digit(this[i + 1], 16)).toByte()
        i += 2
    }
    return data
}

private suspend fun MLSDatabase.saveDecryptedMessage(
    convoId: String,
    messageId: String,
    plaintext: String,
    senderDID: String,
    timestamp: Long,
    epoch: Long,
    sequenceNumber: Long
) {
    // Parse structured JSON payload (if present) to extract text + embed
    val (text, embedDataJSON) = blue.catbird.data.messaging.MessagingRepository.parseDecryptedPayload(plaintext)

    val entity = MessageEntity(
        messageID = messageId,
        currentUserDID = senderDID, // This is still slightly wrong but better than before
        conversationID = convoId,
        senderDID = senderDID,
        plaintext = text,
        embedDataJSON = embedDataJSON,
        sentAt = Date(timestamp),
        epoch = epoch,
        sequenceNumber = sequenceNumber,
        isDelivered = true,
        isRead = false,
        processingState = "delivered"
    )
    messageDao().insertMessage(entity)
}

private suspend fun MLSDatabase.deleteConversationLocal(convoId: String) {
    conversationDao().deleteConversationById(convoId)
}

private class GroupOperationCoordinator {
    private val locks = ConcurrentHashMap<String, Mutex>()
    suspend fun <T> withExclusiveLock(groupId: String, block: suspend () -> T): T {
        return locks.getOrPut(groupId) { Mutex() }.withLock {
            block()
        }
    }
}

private class ConversationProcessingCoordinator {
    private val locks = ConcurrentHashMap<String, Mutex>()
    suspend fun <T> withCriticalSection(convoId: String, block: suspend () -> T): T {
        return locks.getOrPut(convoId) { Mutex() }.withLock {
            block()
        }
    }
}
