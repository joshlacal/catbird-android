package blue.catbird.services.mls

import android.util.Log
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.di.DatabaseProvider
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.util.toHexString
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSSyncEngine @Inject constructor(
    private val client: MLSClient,
    private val apiClient: MLSAPIClient,
    private val databaseProvider: DatabaseProvider,
    private val authRepository: AuthRepository,
    private val recoveryManager: MLSRecoveryManager,
    val ownCommitCache: OwnCommitCache
) {
    companion object {
        private const val TAG = "MLSSyncEngine"
        private const val LOCAL_GROUP_RECOVERY_RETRY_COOLDOWN_MS = 5000L
        private const val MAX_GROUPINFO_FAILURES = 3
        private const val SYNC_INTERVAL_MS = 5_000L
        private const val SYNC_CIRCUIT_BREAKER_THRESHOLD = 5
        private const val SYNC_CIRCUIT_BREAKER_BASE_MS = 30_000L
        private const val SYNC_CIRCUIT_BREAKER_MAX_MS = 300_000L
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val isRunning = AtomicBoolean(false)
    private var pollJob: Job? = null
    private val localRecoveryRetryAfterMs = ConcurrentHashMap<String, Long>()
    private val conversationSyncLocks = ConcurrentHashMap<String, Mutex>()

    // Circuit breaker: conversations that consistently fail GroupInfo (404)
    private val groupInfoFailureCounts = ConcurrentHashMap<String, Int>()

    // Sync loop circuit breaker state
    private var consecutiveFailures = 0

    // Initial sync gate: completes after the first successful sync cycle
    private val _initialSyncComplete = CompletableDeferred<Unit>()
    val initialSyncComplete: Deferred<Unit> = _initialSyncComplete

    private sealed class LocalGroupRecoveryResult {
        data class Recovered(val epoch: Long) : LocalGroupRecoveryResult()
        data class RetryLater(val reason: String) : LocalGroupRecoveryResult()
        data class Failed(val reason: String) : LocalGroupRecoveryResult()
    }

    fun start(userDID: String? = null) {
        if (isRunning.getAndSet(true)) {
            Log.w(TAG, "SyncEngine already running")
            return
        }

        val currentUserDID = userDID ?: (authRepository.authState.value as? AuthState.Authenticated)?.did
        if (currentUserDID == null) {
            Log.w(TAG, "Cannot start SyncEngine: User not authenticated")
            isRunning.set(false)
            return
        }

        Log.i(TAG, "Starting MLSSyncEngine periodic loop for $currentUserDID")

        pollJob = scope.launch {
            // Initial delay to let core UI load
            delay(5000L)

            while (isActive) {
                // Circuit breaker check
                if (consecutiveFailures >= SYNC_CIRCUIT_BREAKER_THRESHOLD) {
                    val cooldown = (SYNC_CIRCUIT_BREAKER_BASE_MS *
                        (1L shl (consecutiveFailures - SYNC_CIRCUIT_BREAKER_THRESHOLD)
                            .coerceAtMost(4)))
                        .coerceAtMost(SYNC_CIRCUIT_BREAKER_MAX_MS)
                    Log.w(TAG, "Circuit breaker active ($consecutiveFailures failures), cooldown ${cooldown}ms")
                    delay(cooldown)
                    consecutiveFailures = 0
                }

                try {
                    syncAllConversations(currentUserDID)
                    consecutiveFailures = 0
                    // Signal initial sync gate on first successful cycle
                    _initialSyncComplete.complete(Unit)
                } catch (e: Exception) {
                    Log.e(TAG, "Sync cycle failed: ${e.message}")
                    consecutiveFailures++
                }

                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        if (!isRunning.getAndSet(false)) return
        Log.i(TAG, "Stopping MLSSyncEngine")
        pollJob?.cancel()
        pollJob = null
    }

    suspend fun syncAll(): Result<Unit> {
        return try {
            val auth = authRepository.authState.value
            if (auth is AuthState.Authenticated) {
                syncAllConversations(auth.did)
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Not authenticated"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Sync all failed: ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun syncAllConversations(userDID: String) {
        val database = databaseProvider.getDatabase(userDID)

        // 1. Fetch latest conversation list from server
        try {
            val result = apiClient.getConversations(limit = 100)
            val fetchedConvos = result.first

            Log.i(TAG, "[Sync] Fetched ${fetchedConvos.size} conversations from server")

            val now = Date()

            // 2. Persist Conversations & Members
            for (convoView in fetchedConvos) {
                val existingConversation = database.conversationDao().getConversation(convoView.groupId)
                val groupIdBytes = convoView.groupId.chunked(2)
                    .map { ((Character.digit(it[0], 16) shl 4) + Character.digit(it[1], 16)).toByte() }
                    .toByteArray()

                val lastMsgTime = convoView.lastMessageAt?.let { Date.from(Instant.parse(it.toString())) }

                if (existingConversation == null) {
                    val convoEntity = ConversationEntity(
                        conversationID = convoView.groupId,
                        currentUserDID = userDID,
                        groupId = groupIdBytes,
                        epoch = convoView.epoch.toLong(),
                        title = convoView.metadata?.name,
                        avatarURL = null,
                        createdAt = convoView.createdAt.let { Date.from(Instant.parse(it.toString())) },
                        updatedAt = now,
                        lastMessageAt = lastMsgTime,
                        isActive = true,
                        needsRejoin = false,
                        rejoinRequestedAt = null,
                        description = convoView.metadata?.description,
                        mutedUntil = null,
                        lastSyncedSeq = 0L
                    )
                    database.conversationDao().insertConversation(convoEntity)
                } else {
                    database.conversationDao().updateConversationServerFields(
                        conversationID = convoView.groupId,
                        groupId = groupIdBytes,
                        epoch = maxOf(existingConversation.epoch, convoView.epoch.toLong()),
                        title = convoView.metadata?.name ?: existingConversation.title,
                        avatarURL = existingConversation.avatarURL,
                        updatedAt = now,
                        lastMessageAt = lastMsgTime ?: existingConversation.lastMessageAt,
                        description = convoView.metadata?.description ?: existingConversation.description
                    )
                }

                if (convoView.members.isNotEmpty()) {
                    database.memberDao().deleteAllMembersForConversation(convoView.groupId)

                    val memberEntities = convoView.members.map { memberView ->
                        MemberEntity(
                            memberID = "${convoView.groupId}_${memberView.did}",
                            conversationID = convoView.groupId,
                            currentUserDID = userDID,
                            did = memberView.did.toString(),
                            leafIndex = memberView.leafIndex ?: 0,
                            role = if (memberView.isAdmin) "admin" else "member",
                            isActive = true,
                            credentialData = memberView.credential?.data,
                            signaturePublicKey = null,
                            addedAt = now,
                            updatedAt = now,
                            avatar = null
                        )
                    }
                    database.memberDao().insertMembers(memberEntities)
                }
            }
            // 2b. Soft-delete stale local conversations not present on server
            val serverConvoIds = fetchedConvos.map { it.groupId }.toSet()
            val localConvoIds = database.conversationDao().getAllActiveConversationIds()
            val orphanedIds = localConvoIds.toSet() - serverConvoIds
            for (orphanId in orphanedIds) {
                Log.i(TAG, "[Sync] Marking orphaned conversation as inactive: $orphanId")
                database.conversationDao().markInactive(orphanId)
            }
            if (orphanedIds.isNotEmpty()) {
                Log.i(TAG, "[Sync] Soft-deleted ${orphanedIds.size} stale local conversations")
            }
        } catch (e: MLSAPIError.RateLimited) {
            val backoffMs = (e.retryAfterSeconds ?: 30) * 1000L
            Log.w(TAG, "Rate limited fetching conversation list — backing off ${backoffMs}ms")
            delay(backoffMs)
            return
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch conversation list: ${e.message}")
        }

        // 3. Sync Content for all active local conversations
        val conversations = database.conversationDao().getActiveConversations(userDID).first()

        for (conversation in conversations) {
            try {
                performSyncConversation(userDID, conversation)
            } catch (e: MLSAPIError.RateLimited) {
                val backoffMs = (e.retryAfterSeconds ?: 30) * 1000L
                Log.w(TAG, "Rate limited during conversation sync — backing off ${backoffMs}ms")
                delay(backoffMs)
                return
            }
        }

        // Step 4: Deferred recovery (spec §8.5)
        runDeferredRecovery(userDID, database)
    }

    private suspend fun runDeferredRecovery(userDID: String, database: blue.catbird.data.local.db.MLSDatabase) {
        // Phase 1: RESET_PENDING conversations (highest priority)
        val resetPending = database.conversationDao().getResetPendingConversations(userDID)
        for (convo in resetPending) {
            try {
                Log.i(TAG, "[DeferredRecovery] Processing RESET_PENDING: ${convo.conversationID}")
                performExternalCommitRejoinLocked(
                    userDID = userDID,
                    conversation = convo,
                    existingGroupId = convo.groupId
                )
                database.conversationDao().clearResetPending(convo.conversationID)
            } catch (e: Exception) {
                Log.e(TAG, "[DeferredRecovery] Reset recovery failed for ${convo.conversationID}: ${e.message}")
            }
            delay(200) // Avoid thundering herd
        }

        // Phase 2: NEEDS_REJOIN conversations
        val needsRejoin = database.conversationDao().getNeedsRejoinConversations(userDID)
        for (convo in needsRejoin) {
            if (!recoveryManager.shouldAutoRecover(convo.conversationID)) continue
            try {
                Log.i(TAG, "[DeferredRecovery] Processing NEEDS_REJOIN: ${convo.conversationID}")
                triggerAutoRecovery(userDID, convo)
            } catch (e: Exception) {
                Log.e(TAG, "[DeferredRecovery] Rejoin failed for ${convo.conversationID}: ${e.message}")
            }
            delay(200)
        }
    }

    suspend fun syncConversation(conversationId: String) {
        val auth = authRepository.authState.value
        if (auth !is AuthState.Authenticated) return
        val userDID = auth.did

        val database = databaseProvider.getDatabase(userDID)
        val conversation = database.conversationDao().getConversation(conversationId)
        if (conversation != null) {
            performSyncConversation(userDID, conversation)
        } else {
            Log.w(TAG, "Cannot sync conversation $conversationId: Not found in DB")
        }
    }

    suspend fun rejoinConversationByExternalCommit(
        conversationId: String,
        existingGroupId: ByteArray? = null,
        seedLastSyncedSeq: Long? = null
    ): Long {
        val auth = authRepository.authState.value as? AuthState.Authenticated
            ?: throw IllegalStateException("Not authenticated")
        val userDID = auth.did
        val syncLock = conversationSyncLocks.getOrPut(conversationId) { Mutex() }

        return syncLock.withLock {
            val database = databaseProvider.getDatabase(userDID)
            val conversation = database.conversationDao().getConversation(conversationId)
                ?: throw MLSConversationError.ConversationNotFound(conversationId)

            performExternalCommitRejoinLocked(
                userDID = userDID,
                conversation = conversation,
                existingGroupId = existingGroupId ?: conversation.groupId,
                seedLastSyncedSeq = seedLastSyncedSeq
            )
        }
    }

    private suspend fun performSyncConversation(userDID: String, conversation: ConversationEntity) {
        val conversationId = conversation.conversationID
        val syncLock = conversationSyncLocks.getOrPut(conversationId) { Mutex() }
        syncLock.withLock {
            val database = databaseProvider.getDatabase(userDID)
            val activeConversation = database.conversationDao().getConversation(conversationId)
            if (activeConversation == null) {
                Log.w(TAG, "Cannot sync conversation $conversationId: Not found in DB")
                return
            }
            var startingSeq = 0L
            var lastHandledSeq = 0L

            // Skip if recovery is in-flight for this conversation
            if (recoveryManager.isRecovering(conversationId)) {
                Log.i(TAG, "[Sync] Skipping $conversationId while auto-recovery is in-flight")
                return
            }

            try {
                val latestMsg = database.messageDao().getLatestMessage(conversationId)
                startingSeq = maxOf(activeConversation.lastSyncedSeq, latestMsg?.sequenceNumber ?: 0L)
                lastHandledSeq = startingSeq
                val hasLocalHistory = activeConversation.lastSyncedSeq > 0L || latestMsg != null

                val (messages, _, _) = apiClient.getMessages(
                    convoId = conversationId,
                    sinceSeq = startingSeq.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    limit = 200,
                    type = "all"
                )

                val groupIdBytes = activeConversation.groupId
                var currentEpoch = activeConversation.epoch
                if (client.groupExists(userDID, groupIdBytes)) {
                    currentEpoch = maxOf(
                        currentEpoch,
                        runCatching { client.getEpoch(userDID, groupIdBytes).toLong() }.getOrDefault(currentEpoch)
                    )
                }

                fun trackHandled(seq: Int) {
                    lastHandledSeq = maxOf(lastHandledSeq, seq.toLong())
                }

                var localRecoveryAttempted = false
                var localRecoveryRecovered = false

                suspend fun ensureLocalGroupState(): Boolean {
                    if (localRecoveryRecovered) return true
                    if (localRecoveryAttempted) return false

                    localRecoveryAttempted = true

                    val now = System.currentTimeMillis()
                    val retryAfter = localRecoveryRetryAfterMs[conversationId] ?: 0L
                    if (retryAfter > now) {
                        Log.d(TAG, "[Recovery] Local recovery cooldown active for $conversationId")
                        return false
                    }

                    return when (
                        val result = attemptLocalGroupRecovery(
                            userDID = userDID,
                            conversation = activeConversation,
                            hasLocalHistory = hasLocalHistory
                        )
                    ) {
                        is LocalGroupRecoveryResult.Recovered -> {
                            localRecoveryRetryAfterMs.remove(conversationId)
                            currentEpoch = result.epoch
                            localRecoveryRecovered = true
                            true
                        }
                        is LocalGroupRecoveryResult.RetryLater -> {
                            localRecoveryRetryAfterMs[conversationId] =
                                System.currentTimeMillis() + LOCAL_GROUP_RECOVERY_RETRY_COOLDOWN_MS
                            Log.w(TAG, "[Recovery] Deferred local recovery for $conversationId: ${result.reason}")
                            false
                        }
                        is LocalGroupRecoveryResult.Failed -> {
                            localRecoveryRetryAfterMs.remove(conversationId)
                            Log.e(TAG, "[Recovery] Local recovery failed for $conversationId: ${result.reason}")
                            false
                        }
                    }
                }

                if (messages.isEmpty()) {
                    if (!client.groupExists(userDID, groupIdBytes)) {
                        Log.i(TAG, "[Sync] Local group state missing with no pending messages for $conversationId")
                        if (!ensureLocalGroupState()) return
                        currentEpoch = maxOf(
                            currentEpoch,
                            runCatching { client.getEpoch(userDID, groupIdBytes).toLong() }
                                .getOrDefault(currentEpoch)
                        )
                    }
                    return
                }

                Log.i(TAG, "[Sync] Found ${messages.size} new messages for $conversationId since seq $startingSeq")

                val sortedMessages = messages.sortedWith(
                    compareBy<blue.catbird.petrel.generated.BlueCatbirdMlsChatDefsMessageView> { it.epoch }
                        .thenBy { it.seq }
                )

                if (!client.groupExists(userDID, groupIdBytes)) {
                    Log.i(TAG, "[Sync] Local group state missing before processing $conversationId")
                    if (!ensureLocalGroupState()) return
                }

                val localEpoch = runCatching { client.getEpoch(userDID, groupIdBytes).toLong() }
                    .getOrDefault(currentEpoch)
                if (localEpoch != currentEpoch) {
                    Log.i(TAG, "[Sync] Using local MLS epoch $localEpoch for $conversationId instead of stored epoch $currentEpoch")
                    currentEpoch = localEpoch
                    if (activeConversation.epoch != localEpoch) {
                        database.conversationDao().updateEpoch(conversationId, localEpoch, Date())
                    }
                }

                for (msg in sortedMessages) {
                    if (msg.messageType == "commit") {
                        // Skip own commits echoed back via sync (spec §5.4)
                        if (ownCommitCache.isOwnCommit(msg.ciphertext.data)) {
                            Log.d(TAG, "[Sync] Skipping own commit echo: ${msg.id}")
                            trackHandled(msg.seq)
                            continue
                        }

                        if (msg.epoch.toLong() <= currentEpoch) {
                            trackHandled(msg.seq)
                            continue
                        }

                        try {
                            val processResult = client.processCommit(
                                userDID = userDID,
                                groupId = groupIdBytes,
                                commitData = msg.ciphertext.data
                            )
                            currentEpoch = maxOf(currentEpoch, processResult.newEpoch.toLong())
                            database.conversationDao().updateEpoch(conversationId, currentEpoch, Date())
                            recoveryManager.clearCommitFailures(conversationId)
                            trackHandled(msg.seq)
                        } catch (e: MLSError.GroupNotFound) {
                            Log.w(TAG, "Missing local group state while processing commit ${msg.id} for $conversationId")
                            if (!ensureLocalGroupState()) return

                            if (msg.epoch.toLong() <= currentEpoch) {
                                trackHandled(msg.seq)
                                continue
                            }

                            try {
                                val processResult = client.processCommit(
                                    userDID = userDID,
                                    groupId = groupIdBytes,
                                    commitData = msg.ciphertext.data
                                )
                                currentEpoch = maxOf(currentEpoch, processResult.newEpoch.toLong())
                                database.conversationDao().updateEpoch(conversationId, currentEpoch, Date())
                                recoveryManager.clearCommitFailures(conversationId)
                                trackHandled(msg.seq)
                            } catch (retryError: MLSError.GroupNotFound) {
                                Log.e(TAG, "Local MLS group state still missing after recovery for $conversationId")
                                triggerAutoRecovery(userDID, activeConversation)
                                return
                            } catch (retryError: Exception) {
                                Log.e(TAG, "Failed to process commit ${msg.id} after recovery: ${retryError.message}")
                                if (recoveryManager.recordCommitFailure(conversationId)) {
                                    Log.e(TAG, "Epoch divergence threshold reached for $conversationId — flagging needsRejoin")
                                    database.conversationDao().markNeedsRejoin(conversationId, true)
                                    break
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to process commit ${msg.id}: ${e.message}")
                            if (recoveryManager.recordCommitFailure(conversationId)) {
                                Log.e(TAG, "Epoch divergence threshold reached for $conversationId — flagging needsRejoin")
                                database.conversationDao().markNeedsRejoin(conversationId, true)
                                break
                            }
                        }
                        continue
                    }

                    try {
                        client.decryptMessage(
                            userDID = userDID,
                            groupId = groupIdBytes,
                            ciphertext = msg.ciphertext.data,
                            conversationID = conversationId,
                            messageID = msg.id
                        )
                        recoveryManager.markHealthy(conversationId)
                        trackHandled(msg.seq)
                    } catch (e: MLSError.GroupNotFound) {
                        Log.w(TAG, "Missing local group state while decrypting ${msg.id} for $conversationId")
                        if (!ensureLocalGroupState()) return

                        try {
                            client.decryptMessage(
                                userDID = userDID,
                                groupId = groupIdBytes,
                                ciphertext = msg.ciphertext.data,
                                conversationID = conversationId,
                                messageID = msg.id
                            )
                            recoveryManager.markHealthy(conversationId)
                            trackHandled(msg.seq)
                        } catch (retryError: MLSError.GroupNotFound) {
                            Log.e(TAG, "Local MLS group state still missing after recovery for $conversationId")
                            triggerAutoRecovery(userDID, activeConversation)
                            return
                        } catch (retryError: MLSError) {
                            if (handleDecryptFailure(userDID, activeConversation, msg.id, retryError)) return
                        } catch (retryError: Exception) {
                            Log.e(TAG, "Failed to decrypt message ${msg.id} after recovery: ${retryError.message}")
                        }
                    } catch (e: MLSAPIError.RateLimited) {
                        // Transient — don't count as failure, propagate for backoff
                        Log.w(TAG, "Rate limited during decrypt for $conversationId, will retry")
                        throw e
                    } catch (e: MLSError) {
                        if (handleDecryptFailure(userDID, activeConversation, msg.id, e)) return
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to decrypt message ${msg.id}: ${e.message}")
                    }
                }
            } catch (e: MLSAPIError.RateLimited) {
                throw e  // Propagate rate limit to sync loop for backoff
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing conversation $conversationId: ${e.message}")
            } finally {
                if (lastHandledSeq > startingSeq) {
                    database.conversationDao().updateLastSyncedSeq(conversationId, lastHandledSeq, Date())
                }
            }
        }
    }

    private suspend fun attemptLocalGroupRecovery(
        userDID: String,
        conversation: ConversationEntity,
        hasLocalHistory: Boolean
    ): LocalGroupRecoveryResult {
        val conversationId = conversation.conversationID

        if (client.groupExists(userDID, conversation.groupId)) {
            val epoch = runCatching { client.getEpoch(userDID, conversation.groupId).toLong() }
                .getOrDefault(conversation.epoch)
            Log.i(TAG, "[Recovery] Local group state already exists for $conversationId after recheck")
            return LocalGroupRecoveryResult.Recovered(epoch)
        }

        // Try Welcome bootstrap for brand-new conversations with no local history
        if (!hasLocalHistory) {
            Log.i(TAG, "[Recovery] No local history for $conversationId; attempting Welcome bootstrap")

            val welcome = try {
                apiClient.getWelcome(conversationId)
            } catch (e: Exception) {
                Log.i(TAG, "[Recovery] Welcome unavailable for $conversationId, falling back to External Commit: ${e.message}")
                null
            }

            if (welcome != null) {
                val joinedGroupId = try {
                    client.joinGroup(userDID = userDID, welcome = welcome)
                } catch (e: Exception) {
                    if (client.groupExists(userDID, conversation.groupId)) {
                        val epoch = runCatching { client.getEpoch(userDID, conversation.groupId).toLong() }
                            .getOrDefault(conversation.epoch)
                        Log.i(TAG, "[Recovery] Local group state appeared during Welcome restore for $conversationId")
                        return LocalGroupRecoveryResult.Recovered(epoch)
                    }
                    Log.w(TAG, "[Recovery] Welcome restore failed for $conversationId: ${e.message}")
                    null
                }

                if (joinedGroupId != null && joinedGroupId.contentEquals(conversation.groupId)) {
                    val recoveredEpoch = try {
                        client.getEpoch(userDID, conversation.groupId).toLong()
                    } catch (e: Exception) {
                        Log.w(TAG, "[Recovery] Welcome restored but epoch unreadable for $conversationId: ${e.message}")
                        null
                    }

                    if (recoveredEpoch != null) {
                        // Insert history boundary marker (spec: §4.2 step 3)
                        insertHistoryBoundary(
                            userDID = userDID,
                            conversationId = conversationId,
                            type = "join_boundary",
                            text = "You joined this conversation"
                        )
                        Log.i(TAG, "[Recovery] Welcome restore succeeded for $conversationId at epoch $recoveredEpoch")
                        return LocalGroupRecoveryResult.Recovered(recoveredEpoch)
                    }
                }
            }
        }

        // Check circuit breaker before External Commit
        val failCount = groupInfoFailureCounts[conversationId] ?: 0
        if (failCount >= MAX_GROUPINFO_FAILURES) {
            Log.w(TAG, "[Recovery] Circuit breaker open for $conversationId ($failCount consecutive GroupInfo failures) — skipping")
            return LocalGroupRecoveryResult.Failed("GroupInfo circuit breaker open after $failCount failures")
        }

        // Fall back to External Commit
        Log.i(TAG, "[Recovery] Attempting External Commit recovery for $conversationId")
        return try {
            val recoveredEpoch = performExternalCommitRejoinLocked(
                userDID = userDID,
                conversation = conversation,
                existingGroupId = conversation.groupId,
                seedLastSyncedSeq = null
            )
            groupInfoFailureCounts.remove(conversationId) // Reset on success
            LocalGroupRecoveryResult.Recovered(recoveredEpoch)
        } catch (e: MLSAPIError) {
            // Track 404 failures for circuit breaker
            if (e is MLSAPIError.HttpError && e.statusCode == 404) {
                val count = (groupInfoFailureCounts[conversationId] ?: 0) + 1
                groupInfoFailureCounts[conversationId] = count
                Log.w(TAG, "[Recovery] GroupInfo 404 for $conversationId (failure $count/$MAX_GROUPINFO_FAILURES)")
            }
            if (e.isRetryable) {
                LocalGroupRecoveryResult.RetryLater("External Commit recovery failed: ${e.message ?: e.javaClass.simpleName}")
            } else {
                LocalGroupRecoveryResult.Failed("External Commit recovery failed: ${e.message ?: e.javaClass.simpleName}")
            }
        } catch (e: Exception) {
            // Also catch non-MLS 404s (e.g. from getGroupInfo)
            if (e.message?.contains("404") == true) {
                val count = (groupInfoFailureCounts[conversationId] ?: 0) + 1
                groupInfoFailureCounts[conversationId] = count
                Log.w(TAG, "[Recovery] GroupInfo 404 for $conversationId (failure $count/$MAX_GROUPINFO_FAILURES)")
            }
            LocalGroupRecoveryResult.Failed("External Commit recovery failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun performExternalCommitRejoinLocked(
        userDID: String,
        conversation: ConversationEntity,
        existingGroupId: ByteArray? = conversation.groupId,
        seedLastSyncedSeq: Long? = null
    ): Long {
        val conversationId = conversation.conversationID
        val mergedEpoch = client.joinByExternalCommit(
            userDID = userDID,
            convoId = conversationId,
            existingGroupId = existingGroupId
        ).toLong()

        val serverTailSeq = runCatching {
            apiClient.getMessages(
                convoId = conversationId,
                limit = 1,
                sinceSeq = null,
                type = "all"
            ).second?.toLong()
        }.onFailure {
            Log.w(TAG, "Unable to fetch server tail sequence after external commit recovery for $conversationId: ${it.message}")
        }.getOrNull()

        val seededLastSyncedSeq = listOfNotNull(seedLastSyncedSeq, serverTailSeq).maxOrNull()
        if (seededLastSyncedSeq != null) {
            databaseProvider.getDatabase(userDID)
                .conversationDao()
                .updateLastSyncedSeq(conversationId, seededLastSyncedSeq, Date())
            Log.i(TAG, "Seeded lastSyncedSeq after external commit recovery for $conversationId: $seededLastSyncedSeq")
        }

        // Update epoch in DB
        databaseProvider.getDatabase(userDID)
            .conversationDao()
            .updateEpoch(conversationId, mergedEpoch, Date())

        recoveryManager.markHealthy(conversationId)

        // Insert history boundary marker (spec: §8.4 step 7)
        insertHistoryBoundary(
            userDID = userDID,
            conversationId = conversationId,
            type = "rejoin_boundary",
            text = "Encryption was reset for this conversation"
        )

        Log.i(TAG, "[Recovery] External Commit recovery succeeded for $conversationId at epoch $mergedEpoch")
        return mergedEpoch
    }

    /**
     * Insert a history boundary system message after joining or rejoining a conversation.
     * Spec §4.2 step 3 (Welcome join) and §8.4 step 7 (External Commit rejoin).
     */
    private suspend fun insertHistoryBoundary(
        userDID: String,
        conversationId: String,
        type: String,
        text: String
    ) {
        try {
            val now = Date()
            val entity = MessageEntity(
                messageID = "sys_${java.util.UUID.randomUUID()}",
                currentUserDID = userDID,
                conversationID = conversationId,
                senderDID = "system",
                plaintext = text,
                contentType = "system",
                sentAt = now,
                epoch = 0L,
                sequenceNumber = 0L,
                isDelivered = true,
                isRead = true,
                isSent = true,
                processingState = "processed",
                systemMessageType = type
            )
            databaseProvider.getDatabase(userDID).messageDao().insertMessage(entity)
            Log.d(TAG, "Inserted history boundary ($type) for $conversationId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to insert history boundary for $conversationId: ${e.message}")
        }
    }

    /**
     * Handle a decryption failure. Records the failure and auto-triggers
     * recovery via External Commit if the threshold is reached (iOS pattern).
     *
     * Returns true if sync should abort for this conversation (recovery triggered).
     */
    private suspend fun handleDecryptFailure(
        userDID: String,
        conversation: ConversationEntity,
        messageId: String,
        error: MLSError
    ): Boolean {
        Log.e(TAG, "Failed to decrypt message $messageId: ${error.message}")

        when (error) {
            is MLSError.RatchetStateDesync,
            is MLSError.DecryptionFailed -> {
                val shouldRecover = recoveryManager.recordDecryptionFailure(
                    conversation.conversationID, messageId
                )
                if (shouldRecover) {
                    triggerAutoRecovery(userDID, conversation)
                    return true
                }
            }
            else -> Unit
        }

        return false
    }

    /**
     * Trigger automatic recovery via External Commit (iOS forceRejoin pattern).
     * Silent, no user interaction required. Deduplicates concurrent attempts.
     */
    private suspend fun triggerAutoRecovery(userDID: String, conversation: ConversationEntity) {
        val conversationId = conversation.conversationID

        if (!recoveryManager.shouldAutoRecover(conversationId)) {
            Log.w(TAG, "[AutoRecovery] Skipping auto-recovery for $conversationId (rate-limited or max attempts)")
            return
        }

        if (!recoveryManager.markRecoveryStarted(conversationId)) {
            Log.d(TAG, "[AutoRecovery] Deduplicated concurrent recovery for $conversationId")
            return
        }

        // Launch recovery in a separate coroutine so it doesn't block the sync loop
        scope.launch {
            try {
                Log.i(TAG, "[AutoRecovery] Starting automatic External Commit recovery for $conversationId")
                val syncLock = conversationSyncLocks.getOrPut(conversationId) { Mutex() }
                syncLock.withLock {
                    performExternalCommitRejoinLocked(
                        userDID = userDID,
                        conversation = conversation,
                        existingGroupId = conversation.groupId,
                        seedLastSyncedSeq = null
                    )
                }
                recoveryManager.markRecoverySucceeded(conversationId)
                Log.i(TAG, "[AutoRecovery] Automatic recovery completed for $conversationId")
            } catch (e: Exception) {
                Log.e(TAG, "[AutoRecovery] Automatic recovery failed for $conversationId: ${e.message}", e)
                recoveryManager.markRecoveryFailed(conversationId, e)
            }
        }
    }
}
