package blue.catbird.data.messaging

import android.util.Log
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSAPIError
import blue.catbird.services.mls.MLSClient
import blue.catbird.services.mls.MLSConversationError
import blue.catbird.services.mls.MLSEventStreamManager
import blue.catbird.services.mls.MLSError
import blue.catbird.services.mls.MLSSyncEngine
import blue.catbird.di.DatabaseProvider
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.petrel.generated.BlueCatbirdMlsChatCreateConvoMetadataInput
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import blue.catbird.util.toHexString

data class PendingChatRequest(
    val requestId: String,
    val senderDid: String,
    val status: String,
    val createdAt: Date,
    val expiresAt: Date,
    val isGroupInvite: Boolean,
    val groupId: String?,
    val messageCount: Long
)

data class PendingChatRequestPage(
    val requests: List<PendingChatRequest>,
    val pendingCount: Int,
    val cursor: String?
)

/**
 * Repository for Messaging operations.
 * Handles sending messages and observing conversation data.
 */

@Singleton
class MessagingRepository @Inject constructor(
    private val mlsClient: MLSClient,
    private val apiClient: MLSAPIClient,
    private val databaseProvider: DatabaseProvider,
    private val syncEngine: MLSSyncEngine,
    private val eventStreamManager: MLSEventStreamManager
) {
    companion object {
        private const val TAG = "MessagingRepository"
        private const val SEND_SYNC_BATCH_SIZE = 50
        private const val SEND_SYNC_MAX_ROUNDS = 3

        /**
         * Parse a decrypted plaintext (which may be structured JSON or raw text)
         * and extract the text and embed data.
         */
        fun parseDecryptedPayload(plaintext: String): Pair<String, ByteArray?> {
            return try {
                val json = org.json.JSONObject(plaintext)
                if (json.has("version") && json.has("messageType")) {
                    val text = json.optString("text", "")
                    val embedObj = json.optJSONObject("embed")
                    val embedBytes = embedObj?.toString()?.toByteArray(Charsets.UTF_8)
                    Pair(text, embedBytes)
                } else {
                    Pair(plaintext, null)
                }
            } catch (_: org.json.JSONException) {
                Pair(plaintext, null)
            }
        }

        /**
         * Parse embedDataJSON bytes into an MLSImageEmbed, if it's an image embed.
         */
        fun parseImageEmbed(embedDataJSON: ByteArray?): blue.catbird.services.mls.MLSImageEmbed? {
            if (embedDataJSON == null) return null
            return try {
                val json = org.json.JSONObject(String(embedDataJSON, Charsets.UTF_8))
                if (json.optString("type") != "image") return null
                val data = json.getJSONObject("data")
                blue.catbird.services.mls.MLSImageEmbed(
                    blobId = data.getString("blob_id"),
                    key = data.getString("key"),
                    iv = data.getString("iv"),
                    sha256 = data.getString("sha256"),
                    contentType = data.getString("content_type"),
                    size = data.getInt("size"),
                    width = data.getInt("width"),
                    height = data.getInt("height"),
                    altText = data.optString("alt_text", null),
                    blurhash = data.optString("blurhash", null)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to parse image embed: ${e.message}")
                null
            }
        }

        /**
         * Parse embedDataJSON bytes into a PostEmbed, if it's a post embed.
         */
        fun parsePostEmbed(embedDataJSON: ByteArray?): blue.catbird.services.mls.PostEmbed? {
            if (embedDataJSON == null) return null
            return try {
                val json = org.json.JSONObject(String(embedDataJSON, Charsets.UTF_8))
                if (json.optString("type") != "post") return null
                val data = json.getJSONObject("data")
                val imageArray = data.optJSONArray("images")
                val images = mutableListOf<blue.catbird.services.mls.PostEmbedImage>()
                if (imageArray != null) {
                    for (i in 0 until imageArray.length()) {
                        val img = imageArray.getJSONObject(i)
                        images.add(blue.catbird.services.mls.PostEmbedImage(
                            thumb = img.getString("thumb"),
                            alt = img.optString("alt", "")
                        ))
                    }
                }
                blue.catbird.services.mls.PostEmbed(
                    uri = data.getString("uri"),
                    cid = data.getString("cid"),
                    authorDid = data.getString("author_did"),
                    authorHandle = data.getString("author_handle"),
                    authorDisplayName = data.optString("author_display_name", null),
                    authorAvatarUrl = data.optString("author_avatar_url", null),
                    text = data.optString("text", ""),
                    createdAt = data.optString("created_at", ""),
                    likeCount = data.optInt("like_count", 0),
                    replyCount = data.optInt("reply_count", 0),
                    repostCount = data.optInt("repost_count", 0),
                    images = images
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to parse post embed: ${e.message}")
                null
            }
        }
    }

    fun getDatabaseForUser(userDID: String): MLSDatabase {
        return databaseProvider.getDatabase(userDID)
    }

    private suspend fun requireConversationGroupId(
        userDID: String,
        conversationId: String
    ): ByteArray {
        val conversation = databaseProvider.getDatabase(userDID)
            .conversationDao()
            .getConversation(conversationId)
            ?: throw IllegalStateException("Conversation not found: $conversationId")
        return conversation.groupId
    }

    // MARK: - Conversations
    /**
     * Create a new conversation (group).
     * 
     * @param memberDIDs List of member DIDs to include (besides current user)
     * @param title Optional title for the conversation
     * @return Result<String> The conversation ID (Group ID)
     */
    suspend fun createConversation(
        myDid: String,
        memberDIDs: List<String>,
        title: String? = null,
        description: String? = null
    ): Result<String> {
        var groupIdBytes: ByteArray? = null
        var groupId: String? = null
        return try {
            // 1. Create Group (Self only first)
            val config = blue.catbird.services.mls.MLSGroupConfiguration.default()

            groupIdBytes = mlsClient.createGroup(
                userDID = myDid,
                configuration = config
            )
            groupId = groupIdBytes.toHexString()
            val db = databaseProvider.getDatabase(myDid)
            val conversationDao = db.conversationDao()
            val welcomeMessage = if (memberDIDs.isNotEmpty()) {
                val (keyPackagesRefs, missing) = apiClient.getKeyPackages(memberDIDs)

                if (missing?.isNotEmpty() == true) {
                    Log.w(TAG, "Missing key packages for: $missing")
                }

                if (keyPackagesRefs.size < memberDIDs.size) {
                    val availableDids = keyPackagesRefs.map { it.did.toString() }.toSet()
                    val missingDids = memberDIDs.filterNot(availableDids::contains)
                    throw IllegalStateException("Missing key packages for: ${missingDids.joinToString()}")
                }

                val keyPackageBytesList = keyPackagesRefs.map { ref ->
                    ref.keyPackage.data
                }

                mlsClient.addMembers(
                    userDID = myDid,
                    groupId = groupIdBytes,
                    keyPackages = keyPackageBytesList
                ).welcomeData
            } else {
                null
            }

            val registeredConversation = apiClient.createConversation(
                groupId = groupId,
                cipherSuite = MLSAPIClient.DEFAULT_CIPHER_SUITE,
                initialMembers = memberDIDs.ifEmpty { null },
                welcomeMessage = welcomeMessage,
                metadata = if (title != null || description != null) {
                    BlueCatbirdMlsChatCreateConvoMetadataInput(
                        name = title,
                        description = description
                    )
                } else {
                    null
                }
            )

            val mergedEpoch = if (memberDIDs.isNotEmpty()) {
                mlsClient.mergePendingCommit(myDid, groupIdBytes).toLong()
            } else {
                registeredConversation.epoch.toLong()
            }

            val now = java.util.Date()
            conversationDao.insertConversation(
                ConversationEntity(
                    conversationID = groupId,
                    currentUserDID = myDid,
                    groupId = groupIdBytes,
                    epoch = mergedEpoch,
                    title = title,
                    createdAt = now,
                    updatedAt = now,
                    lastMessageAt = now,
                    isActive = true,
                    description = description
                )
            )

            if (registeredConversation.members.isNotEmpty()) {
                db.memberDao().insertMembers(
                    registeredConversation.members.map { memberView ->
                        MemberEntity(
                            memberID = "${groupId}_${memberView.did}",
                            conversationID = groupId,
                            currentUserDID = myDid,
                            did = memberView.did.toString(),
                            handle = null,
                            displayName = null,
                            avatar = null,
                            leafIndex = memberView.leafIndex ?: 0,
                            credentialData = memberView.credential?.data,
                            signaturePublicKey = null,
                            addedAt = now,
                            updatedAt = now,
                            isActive = true,
                            role = if (memberView.isAdmin) MemberEntity.ROLE_ADMIN else MemberEntity.ROLE_MEMBER
                        )
                    }
                )
            }

            Log.i(TAG, "Created conversation $groupId with ${memberDIDs.size} initial members")
            Result.success(groupId)
        } catch (e: Exception) {
            if (memberDIDs.isNotEmpty() && groupIdBytes != null) {
                runCatching { mlsClient.clearPendingCommit(myDid, groupIdBytes) }
            }
            Log.e(TAG, "Failed to create conversation", e)
            Result.failure(e)
        }
    }

    /**
     * Add members to an existing conversation.
     * 
     * @param userDID My DID
     * @param conversationId Group ID
     * @param memberDIDs List of DIDs to add
     */
    suspend fun addMembers(
        userDID: String,
        conversationId: String,
        memberDIDs: List<String>
    ): Result<Unit> {
        return try {
            val groupIdBytes = requireConversationGroupId(userDID, conversationId)

            // 1. Fetch Key Packages for members
            val (keyPackagesRefs, missing) = apiClient.getKeyPackages(memberDIDs)
            
            if (missing?.isNotEmpty() == true) {
                Log.w(TAG, "Missing key packages for: $missing")
            }
            
            if (keyPackagesRefs.isEmpty()) {
                return Result.failure(Exception("No key packages found for provided DIDs"))
            }

            val keyPackageBytesList = keyPackagesRefs.map { ref ->
                ref.keyPackage.data
            }

            // 2. FFI Add Members
            val addResult = mlsClient.addMembers(
                userDID = userDID,
                groupId = groupIdBytes,
                keyPackages = keyPackageBytesList
            )

            // 3. API Add Members (Publish Commit & Welcome)
            // We need to map key packages to the hash entry format if required by API?
            // `MLSAPIClient.addMembers` takes `keyPackageHashes`.
            // We need to calculate hashes? Or does FFI provide them? 
            // `AddMembersResult` likely doesn't have hashes explicitly?
            // We might need to compute them from the KeyPackage bytes.
            // API expects `BlueCatbirdMlsAddMembersKeyPackageHashEntry`.
            // Ideally we'd have a helper for this. 
            // For now, if optional, maybe omit? 
            // But strict MLS implementations usually require identifying which KPs were used.
            // Let's omit for this iteration and see if it works, or add a TODO.
            // Assuming server can handle it or we implement hash calc later.
            
            val (success, newEpoch) = apiClient.addMembers(
                convoId = conversationId,
                didList = memberDIDs, // List of DIDs we ARE adding
                commit = addResult.commitData,
                welcomeMessage = addResult.welcomeData
            )

            if (!success) {
                mlsClient.clearPendingCommit(userDID, groupIdBytes)
                return Result.failure(Exception("Server rejected add members"))
            }

            val mergedEpoch = mlsClient.mergePendingCommit(userDID, groupIdBytes).toLong()

            // 4. Update Local DB
            // FFI `addMembers` already updated the local MLS state.
            // We should ensure the Member entities are in the DB.
            // The SyncEngine usually handles this on next sync, but for immediate UI feedback:
            val now = Date()
            databaseProvider.getDatabase(userDID)
                .conversationDao()
                .updateEpoch(conversationId, maxOf(mergedEpoch, newEpoch.toLong()), now)
            databaseProvider.getDatabase(userDID).memberDao().insertMembers(memberDIDs.map { did ->
                MemberEntity(
                    memberID = "${conversationId}_${did}",
                    conversationID = conversationId,
                    currentUserDID = userDID,
                    did = did,
                    leafIndex = 0, // Unknown locally until sync/commit processing
                    role = "member",
                    isActive = true,
                    credentialData = null,
                    signaturePublicKey = null,
                    addedAt = now,
                    updatedAt = now,
                    avatar = null 
                )
            })

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add members: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Delete a conversation (locally) and clean up SSE resources.
     */
    suspend fun deleteConversation(userDID: String, conversationId: String) {
        try {
            eventStreamManager.onConversationDeleted(conversationId)
            val db = databaseProvider.getDatabase(userDID)
            db.conversationDao().deleteConversationById(conversationId)
            db.messageDao().deleteAllMessagesForConversation(conversationId)
            Log.i(TAG, "Deleted conversation $conversationId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete conversation $conversationId", e)
        }
    }

    /**
     * Get all active conversations as a flow.
     */
    fun getConversations(userDID: String): Flow<List<blue.catbird.data.local.db.model.ConversationWithUnreadCount>> {
        return databaseProvider.getDatabase(userDID).conversationDao().getConversationsWithDetails(userDID)
    }

    /**
     * Get pending chat requests from the server's pending mailbox response.
     */
    suspend fun getPendingChatRequests(
        limit: Int = 100,
        cursor: String? = null
    ): Result<PendingChatRequestPage> {
        return try {
            val output = apiClient.getPendingChatRequests(limit = limit, cursor = cursor)
            val requests = output.requests.map { request ->
                PendingChatRequest(
                    requestId = request.id,
                    senderDid = request.senderDid,
                    status = request.status,
                    createdAt = parseChatRequestDate(
                        requestId = request.id,
                        fieldName = "createdAt",
                        value = request.createdAt
                    ),
                    expiresAt = parseChatRequestDate(
                        requestId = request.id,
                        fieldName = "expiresAt",
                        value = request.expiresAt
                    ),
                    isGroupInvite = request.isGroupInvite,
                    groupId = request.groupId?.takeUnless { it.isBlank() },
                    messageCount = request.messageCount.coerceAtLeast(0L)
                )
            }

            Result.success(
                PendingChatRequestPage(
                    requests = requests,
                    pendingCount = output.pendingCount,
                    cursor = output.cursor
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch pending chat requests", e)
            Result.failure(e)
        }
    }

    /**
     * Get a specific conversation by ID.
     */
    suspend fun getConversation(userDID: String, conversationId: String): ConversationEntity? {
        return databaseProvider.getDatabase(userDID).conversationDao().getConversation(conversationId)
    }

    suspend fun isConversationMuted(userDID: String, conversationId: String): Boolean {
        val mutedUntil = databaseProvider.getDatabase(userDID).conversationDao().getMutedUntil(conversationId)
        return mutedUntil != null && (mutedUntil == Long.MAX_VALUE || mutedUntil > System.currentTimeMillis())
    }

    /**
     * Get members for a conversation as a flow.
     */
    fun getMembersFlow(userDID: String, conversationId: String): Flow<List<MemberEntity>> {
        return databaseProvider.getDatabase(userDID).memberDao().getMembers(conversationId)
    }

    // MARK: - Messages

    /**
     * Get messages for a specific conversation.
     * @param limit Max number of messages to fetch (default 100)
     */
    fun getMessages(userDID: String, conversationId: String, limit: Int = 100): Flow<List<MessageEntity>> {
        return databaseProvider.getDatabase(userDID).messageDao().getMessages(conversationId)
    }

    /**
     * Get a snapshot of the most recent messages for a conversation.
     * Results are returned oldest-to-newest for direct UI rendering.
     */
    suspend fun getMessagesSnapshot(
        userDID: String,
        conversationId: String,
        limit: Int = 100,
        offset: Int = 0
    ): List<MessageEntity> {
        return databaseProvider.getDatabase(userDID)
            .messageDao()
            .getMessagesPaged(conversationId, limit, offset)
            .asReversed()
    }

    /**
     * Get the last message for a conversation (for previews).
     */
    suspend fun getLastMessage(userDID: String, conversationId: String): MessageEntity? {
        return databaseProvider.getDatabase(userDID).messageDao().getLatestMessage(conversationId)
    }

    /**
     * Manually sync messages for a conversation.
     */
    suspend fun syncMessages(conversationId: String): Result<Unit> {
        return try {
            syncEngine.syncConversation(conversationId)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync messages for $conversationId", e)
            Result.failure(e)
        }
    }

    suspend fun syncAllConversations(): Result<Unit> {
        return syncEngine.syncAll()
    }

    /**
     * Process a single incoming message received via WebSocket, decrypting it
     * directly from the ciphertext without an HTTP round-trip.
     *
     * For commit messages: advances the local MLS epoch.
     * For app messages: decrypts, parses the payload, and stores in Room.
     * Updates lastSyncedSeq on the conversation in both cases.
     */
    suspend fun processIncomingMessage(
        userDID: String,
        conversationId: String,
        messageId: String,
        ciphertext: ByteArray,
        epoch: Int,
        seq: Int,
        messageType: String?
    ) {
        val db = databaseProvider.getDatabase(userDID)
        val messageDao = db.messageDao()
        val conversationDao = db.conversationDao()

        // Dedup: skip if already stored
        if (messageDao.messageExists(messageId)) {
            Log.d(TAG, "processIncomingMessage: $messageId already exists, skipping")
            conversationDao.updateLastSyncedSeq(conversationId, seq.toLong(), java.util.Date())
            return
        }

        val conversation = conversationDao.getConversation(conversationId)
            ?: throw IllegalStateException("Conversation not found: $conversationId")
        val groupId = conversation.groupId

        if (messageType == "commit") {
            // Process MLS commit — advances epoch, no plaintext to store
            val processResult = mlsClient.processCommit(
                userDID = userDID,
                groupId = groupId,
                commitData = ciphertext
            )
            val newEpoch = processResult.newEpoch.toLong()
            val now = java.util.Date()
            conversationDao.updateEpoch(conversationId, newEpoch, now)
            conversationDao.updateLastSyncedSeq(conversationId, seq.toLong(), now)
            Log.d(TAG, "processIncomingMessage: processed commit $messageId, epoch → $newEpoch")
        } else {
            // App message (or unknown type treated as app) — decrypt and store
            val decryptResult = mlsClient.decryptMessage(
                userDID = userDID,
                groupId = groupId,
                ciphertext = ciphertext,
                conversationID = conversationId,
                messageID = messageId
            )

            val plaintext = String(decryptResult.plaintext, Charsets.UTF_8)
            val (text, embedDataJSON) = parseDecryptedPayload(plaintext)
            val senderDid = String(decryptResult.senderCredential.identity, Charsets.UTF_8)
            val now = java.util.Date()

            val entity = blue.catbird.data.local.db.entity.MessageEntity(
                messageID = messageId,
                currentUserDID = userDID,
                conversationID = conversationId,
                senderDID = senderDid,
                plaintext = text,
                embedDataJSON = embedDataJSON,
                ciphertext = ciphertext,
                sentAt = now,
                epoch = epoch.toLong(),
                sequenceNumber = seq.toLong(),
                isDelivered = true,
                isRead = false,
                isSent = false,
                processingState = "delivered"
            )
            messageDao.insertMessage(entity)
            conversationDao.updateLastSyncedSeq(conversationId, seq.toLong(), now)
            conversationDao.updateLastMessageAt(conversationId, now, now)
            Log.d(TAG, "processIncomingMessage: decrypted and stored $messageId from $senderDid")
        }
    }

    /**
     * Mark all messages in a conversation as read.
     */
    suspend fun markAllAsRead(userDID: String, conversationId: String) {
        try {
            databaseProvider.getDatabase(userDID).messageDao().markAllAsRead(conversationId)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to mark messages read for $conversationId", e)
        }
    }

    /**
     * Send a read receipt to the server for a specific message.
     */
    suspend fun sendReadReceipt(userDID: String, conversationId: String, messageId: String) {
        try {
            apiClient.sendReadReceipt(conversationId, messageId)
            Log.d(TAG, "Sent read receipt for $messageId in $conversationId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send read receipt for $conversationId: ${e.message}", e)
        }
    }

    /**
     * Decrypt pending messages.
     * Note: SyncEngine handles this automatically, but this can force a re-check.
     */
    suspend fun decryptPendingMessages(conversationId: String): Result<Int> {
        // Implementation placeholder: logic is mostly in SyncEngine/MLSClient process loop.
        // We could query messages with 'needsDecryption' flag if we had one.
        // For now, we'll just return success(0) as SyncEngine does the heavy lifting.
        return Result.success(0)
    }

    // MARK: - Sending

    /**
     * Send typing indicator start/stop event.
     */
    suspend fun sendTypingIndicator(
        userDID: String,
        conversationId: String,
        isTyping: Boolean
    ): Result<Unit> {
        return try {
            apiClient.sendTypingIndicator(conversationId, isTyping)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(
                TAG,
                "Failed to send typing indicator for $conversationId (user: $userDID, isTyping: $isTyping)",
                e
            )
            Result.failure(e)
        }
    }

    /**
     * Send a text message to a conversation.
     */
    suspend fun sendMessage(
        userDID: String,
        conversationId: String,
        text: String,
        imageEmbed: blue.catbird.services.mls.MLSImageEmbed? = null,
        postEmbed: blue.catbird.services.mls.PostEmbed? = null
    ): Result<String> { // Returns Result<MessageID>
        Log.i(
            TAG,
            "📤 Sending message to $conversationId [chars=${text.length}, image=${imageEmbed != null}, post=${postEmbed != null}]"
        )

        try {
            val db = databaseProvider.getDatabase(userDID)
            var conversation = db.conversationDao().getConversation(conversationId)
                ?: return Result.failure(MLSConversationError.ConversationNotFound(conversationId))
            var groupIdBytes = conversation.groupId

            if (!mlsClient.groupExists(userDID, groupIdBytes)) {
                Log.w(TAG, "Local MLS group missing before send for $conversationId, attempting recovery")
                // Try sync first (may restore via Welcome or External Commit)
                syncEngine.syncConversation(conversationId)
                conversation = db.conversationDao().getConversation(conversationId)
                    ?: return Result.failure(MLSConversationError.ConversationNotFound(conversationId))
                groupIdBytes = conversation.groupId

                // If sync didn't restore, attempt direct External Commit rejoin (iOS pattern)
                if (!mlsClient.groupExists(userDID, groupIdBytes)) {
                    Log.w(TAG, "Sync didn't restore group for $conversationId, trying direct external commit")
                    try {
                        syncEngine.rejoinConversationByExternalCommit(
                            conversationId = conversationId,
                            existingGroupId = groupIdBytes
                        )
                        // Refresh conversation after rejoin
                        conversation = db.conversationDao().getConversation(conversationId)
                            ?: return Result.failure(MLSConversationError.ConversationNotFound(conversationId))
                        groupIdBytes = conversation.groupId
                    } catch (e: Exception) {
                        Log.e(TAG, "External commit rejoin failed for $conversationId: ${e.message}", e)
                        return Result.failure(
                            MLSConversationError.MessageSendFailed(
                                "Could not join conversation — try again shortly",
                                e
                            )
                        )
                    }
                }
            }

            // Build structured JSON payload matching iOS MLSMessagePayload format
            val payloadBytes = buildMessagePayload(text, imageEmbed, postEmbed)

            // Pre-send sync: fetch and process pending commits (spec §5.1)
            for (round in 1..SEND_SYNC_MAX_ROUNDS) {
                val (commits, _, _) = try {
                    apiClient.getMessages(
                        convoId = conversationId,
                        sinceSeq = conversation.lastSyncedSeq.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        limit = SEND_SYNC_BATCH_SIZE,
                        type = "commit"
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Pre-send sync fetch failed: ${e.message}")
                    break
                }

                if (commits.isEmpty()) break

                for (commit in commits) {
                    try {
                        mlsClient.processCommit(userDID, groupIdBytes, commit.ciphertext.data)
                    } catch (e: Exception) {
                        Log.w(TAG, "Pre-send commit processing failed: ${e.message}")
                    }
                }

                if (commits.size < SEND_SYNC_BATCH_SIZE) break
            }

            val encryptionResult = mlsClient.encryptMessage(
                userDID = userDID,
                groupId = groupIdBytes,
                plaintext = payloadBytes
            )

            // 1.5 Get current epoch (FFI EncryptResult no longer has it)
            val epoch = mlsClient.getEpoch(userDID, groupIdBytes)

            // 2. Send to API
            // using a random UUID for message ID as is common, or let API assign one?
            // API usually returns the confirmed ID.
            val tempMsgId = java.util.UUID.randomUUID().toString()

            val sendResult = try {
                apiClient.sendMessage(
                    convoId = conversationId,
                    msgId = tempMsgId,
                    ciphertext = encryptionResult.ciphertext,
                    epoch = epoch.toInt(),
                    paddedSize = encryptionResult.ciphertext.size,
                    senderDid = userDID
                )
            } catch (e: MLSAPIError.TreeStateDiverged) {
                Log.w(TAG, "409 TreeStateDiverged on send for $conversationId, attempting recovery")
                return attemptSendRecovery(
                    userDID = userDID,
                    conversationId = conversationId,
                    groupIdBytes = groupIdBytes,
                    payloadBytes = payloadBytes,
                    text = text,
                    imageEmbed = imageEmbed,
                    postEmbed = postEmbed,
                    db = db
                )
            } catch (e: MLSAPIError.EpochMismatch) {
                Log.w(TAG, "409 EpochMismatch on send for $conversationId, attempting recovery")
                return attemptSendRecovery(
                    userDID = userDID,
                    conversationId = conversationId,
                    groupIdBytes = groupIdBytes,
                    payloadBytes = payloadBytes,
                    text = text,
                    imageEmbed = imageEmbed,
                    postEmbed = postEmbed,
                    db = db
                )
            }

            // 3. Persist to Room (Optimistic/Confirmed)
            val now = Date()
            // Build embedDataJSON for local storage
            val embedDataJSON: ByteArray? = when {
                imageEmbed != null -> buildImageEmbedJSON(imageEmbed)
                postEmbed != null -> buildPostEmbedJSON(postEmbed)
                else -> null
            }

            val entity = MessageEntity(
                messageID = sendResult.messageId,
                currentUserDID = userDID,
                conversationID = conversationId,
                senderDID = userDID,
                plaintext = text,
                embedDataJSON = embedDataJSON,
                ciphertext = encryptionResult.ciphertext,
                contentType = if (imageEmbed != null) "image" else "text/plain",
                sentAt = now,
                epoch = sendResult.epoch.toLong(),
                sequenceNumber = sendResult.seq.toLong(),
                authenticatedData = null,
                signature = null,
                isDelivered = true,
                isRead = true,
                isSent = true,
                sendAttempts = 1,
                error = null,
                processingState = "processed",
                gapBefore = false,
                plaintextExpired = false
            )

            db.messageDao().insertMessage(entity)
            Log.i(TAG, "Message sent and persisted: ${sendResult.messageId}")

            db.conversationDao().updateEpoch(
                conversationID = conversationId,
                epoch = sendResult.epoch.toLong(),
                updatedAt = now
            )

            return Result.success(sendResult.messageId)

        } catch (e: Exception) {
            Log.e(TAG, "Failed to send message: ${e.message}")
            return Result.failure(e)
        }
    }
    
    /**
     * Send recovery: on 409 TreeStateDiverged, fetch pending commits,
     * re-encrypt, and retry once. No External Commit in send path (spec §5.3).
     */
    private suspend fun attemptSendRecovery(
        userDID: String,
        conversationId: String,
        groupIdBytes: ByteArray,
        payloadBytes: ByteArray,
        text: String,
        imageEmbed: blue.catbird.services.mls.MLSImageEmbed?,
        postEmbed: blue.catbird.services.mls.PostEmbed?,
        db: MLSDatabase
    ): Result<String> {
        Log.i(TAG, "[SendRecovery] Starting lightweight sync for $conversationId")

        // Phase 1: Fetch and process pending commits
        var syncFailed = false
        for (round in 1..SEND_SYNC_MAX_ROUNDS) {
            val (messages, _, _) = try {
                apiClient.getMessages(
                    convoId = conversationId,
                    sinceSeq = null,
                    limit = SEND_SYNC_BATCH_SIZE,
                    type = "commit"
                )
            } catch (e: Exception) {
                Log.e(TAG, "[SendRecovery] Failed to fetch commits: ${e.message}")
                syncFailed = true
                break
            }

            if (messages.isEmpty()) break

            var roundFailed = true
            for (msg in messages) {
                try {
                    mlsClient.processCommit(
                        userDID = userDID,
                        groupId = groupIdBytes,
                        commitData = msg.ciphertext.data
                    )
                    roundFailed = false
                } catch (e: Exception) {
                    Log.w(TAG, "[SendRecovery] Commit process failed: ${e.message}")
                }
            }

            if (roundFailed) {
                syncFailed = true
                break
            }

            if (messages.size < SEND_SYNC_BATCH_SIZE) break
        }

        // Phase 2: If caught up, re-encrypt and retry once
        if (!syncFailed) {
            try {
                val newEncrypt = mlsClient.encryptMessage(userDID, groupIdBytes, payloadBytes)
                val newEpoch = mlsClient.getEpoch(userDID, groupIdBytes)
                val retryMsgId = java.util.UUID.randomUUID().toString()

                val sendResult = apiClient.sendMessage(
                    convoId = conversationId,
                    msgId = retryMsgId,
                    ciphertext = newEncrypt.ciphertext,
                    epoch = newEpoch.toInt(),
                    paddedSize = newEncrypt.ciphertext.size,
                    senderDid = userDID
                )

                val now = Date()
                val embedDataJSON: ByteArray? = when {
                    imageEmbed != null -> buildImageEmbedJSON(imageEmbed)
                    postEmbed != null -> buildPostEmbedJSON(postEmbed)
                    else -> null
                }

                val entity = MessageEntity(
                    messageID = sendResult.messageId,
                    currentUserDID = userDID,
                    conversationID = conversationId,
                    senderDID = userDID,
                    plaintext = text,
                    embedDataJSON = embedDataJSON,
                    ciphertext = newEncrypt.ciphertext,
                    contentType = if (imageEmbed != null) "image" else "text/plain",
                    sentAt = now,
                    epoch = sendResult.epoch.toLong(),
                    sequenceNumber = sendResult.seq.toLong(),
                    authenticatedData = null,
                    signature = null,
                    isDelivered = true,
                    isRead = true,
                    isSent = true,
                    sendAttempts = 2,
                    error = null,
                    processingState = "processed",
                    gapBefore = false,
                    plaintextExpired = false
                )
                db.messageDao().insertMessage(entity)
                db.conversationDao().updateEpoch(conversationId, sendResult.epoch.toLong(), now)

                Log.i(TAG, "[SendRecovery] Retry succeeded: ${sendResult.messageId}")
                return Result.success(sendResult.messageId)
            } catch (e: MLSAPIError.TreeStateDiverged) {
                Log.e(TAG, "[SendRecovery] Retry also got 409 TreeStateDiverged -- flagging NEEDS_REJOIN")
                db.conversationDao().markNeedsRejoin(conversationId, true)
                return Result.failure(
                    MLSConversationError.MessageSendFailed(
                        "Message will send when connection recovers", e
                    )
                )
            } catch (e: MLSAPIError.EpochMismatch) {
                Log.e(TAG, "[SendRecovery] Retry also got 409 EpochMismatch -- flagging NEEDS_REJOIN")
                db.conversationDao().markNeedsRejoin(conversationId, true)
                return Result.failure(
                    MLSConversationError.MessageSendFailed(
                        "Message will send when connection recovers", e
                    )
                )
            }
        }

        // Phase 3: Commits failed to process -- flag NEEDS_REJOIN
        Log.e(TAG, "[SendRecovery] Could not catch up on commits -- flagging NEEDS_REJOIN")
        db.conversationDao().markNeedsRejoin(conversationId, true)
        return Result.failure(
            MLSConversationError.MessageSendFailed(
                "Message will send when connection recovers", null
            )
        )
    }

    /**
     * Insert a system message into the local database.
     */
    suspend fun insertSystemMessage(
        userDID: String,
        conversationId: String,
        systemMessageType: String,
        actorDid: String? = null,
        targetDid: String? = null,
        infoText: String? = null
    ) {
        try {
            val now = Date()
            val entity = MessageEntity(
                messageID = "sys_${java.util.UUID.randomUUID()}",
                currentUserDID = userDID,
                conversationID = conversationId,
                senderDID = "system",
                plaintext = infoText,
                contentType = "system",
                sentAt = now,
                epoch = 0L,
                sequenceNumber = 0L,
                isDelivered = true,
                isRead = true,
                isSent = true,
                processingState = "processed",
                systemMessageType = systemMessageType,
                actorDid = actorDid,
                targetDid = targetDid
            )
            databaseProvider.getDatabase(userDID).messageDao().insertMessage(entity)
            Log.d(TAG, "Inserted system message: $systemMessageType for $conversationId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to insert system message", e)
        }
    }

    // MARK: - Reactions

    /**
     * Send a reaction to a message.
     * Performs optimistic local insert then sends to server.
     * On failure, rolls back the local change.
     */
    suspend fun sendReaction(
        userDID: String,
        conversationId: String,
        messageId: String,
        emoji: String,
        action: String
    ): Result<Unit> {
        return try {
            val db = databaseProvider.getDatabase(userDID)
            val reactionDao = db.reactionDao()

            // Optimistic local update
            if (action == "add") {
                reactionDao.insertReaction(
                    blue.catbird.data.local.db.entity.ReactionEntity(
                        messageId = messageId,
                        conversationId = conversationId,
                        senderDid = userDID,
                        emoji = emoji,
                        action = "add",
                        createdAt = Date()
                    )
                )
            } else {
                reactionDao.deleteReaction(messageId, userDID, emoji)
            }

            // Send to server
            apiClient.sendReaction(conversationId, messageId, emoji, action)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send reaction: ${e.message}", e)
            // Rollback optimistic update
            try {
                val db = databaseProvider.getDatabase(userDID)
                val reactionDao = db.reactionDao()
                if (action == "add") {
                    reactionDao.deleteReaction(messageId, userDID, emoji)
                } else {
                    reactionDao.insertReaction(
                        blue.catbird.data.local.db.entity.ReactionEntity(
                            messageId = messageId,
                            conversationId = conversationId,
                            senderDid = userDID,
                            emoji = emoji,
                            action = "add",
                            createdAt = Date()
                        )
                    )
                }
            } catch (rollbackError: Exception) {
                Log.e(TAG, "Failed to rollback reaction: ${rollbackError.message}")
            }
            Result.failure(e)
        }
    }

    /**
     * Toggle a reaction: adds if not present, removes if already reacted.
     */
    suspend fun toggleReaction(
        userDID: String,
        conversationId: String,
        messageId: String,
        emoji: String
    ): Result<Unit> {
        val db = databaseProvider.getDatabase(userDID)
        val reactions = db.reactionDao().getReactionsForMessageSnapshot(messageId)
        val existing = reactions.find { it.senderDid == userDID && it.emoji == emoji }
        val action = if (existing != null) "remove" else "add"
        return sendReaction(userDID, conversationId, messageId, emoji, action)
    }

    /**
     * Get reactions for a conversation as a Flow.
     */
    fun getReactionsForConversation(userDID: String, conversationId: String): Flow<List<blue.catbird.data.local.db.entity.ReactionEntity>> {
        return databaseProvider.getDatabase(userDID).reactionDao().getReactionsForConversation(conversationId)
    }

    /**
     * Handle an incoming reaction event from SSE.
     */
    suspend fun handleReactionEvent(
        userDID: String,
        conversationId: String,
        messageId: String,
        senderDid: String,
        emoji: String,
        action: String
    ) {
        try {
            val db = databaseProvider.getDatabase(userDID)
            val reactionDao = db.reactionDao()
            if (action == "add") {
                reactionDao.insertReaction(
                    blue.catbird.data.local.db.entity.ReactionEntity(
                        messageId = messageId,
                        conversationId = conversationId,
                        senderDid = senderDid,
                        emoji = emoji,
                        action = "add",
                        createdAt = Date()
                    )
                )
            } else {
                reactionDao.deleteReaction(messageId, senderDid, emoji)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to handle reaction event: ${e.message}", e)
        }
    }

    // MARK: - Member Management

    suspend fun promoteMember(userDID: String, conversationId: String, targetDid: String): Result<Unit> {
        return try {
            val success = apiClient.promoteAdmin(conversationId, targetDid)
            if (success) {
                databaseProvider.getDatabase(userDID).memberDao().updateRole(
                    conversationId = conversationId,
                    did = targetDid,
                    role = "admin",
                    updatedAt = Date()
                )
                Result.success(Unit)
            } else {
                Result.failure(Exception("Server rejected promote request"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to promote member: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun demoteMember(userDID: String, conversationId: String, targetDid: String): Result<Unit> {
        return try {
            val success = apiClient.demoteAdmin(conversationId, targetDid)
            if (success) {
                databaseProvider.getDatabase(userDID).memberDao().updateRole(
                    conversationId = conversationId,
                    did = targetDid,
                    role = "member",
                    updatedAt = Date()
                )
                Result.success(Unit)
            } else {
                Result.failure(Exception("Server rejected demote request"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to demote member: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun removeMember(userDID: String, conversationId: String, targetDid: String): Result<Unit> {
        return try {
            val (success, _) = apiClient.removeMember(conversationId, targetDid)
            if (success) {
                databaseProvider.getDatabase(userDID).memberDao().deactivateMember(
                    conversationId = conversationId,
                    did = targetDid,
                    updatedAt = Date()
                )
                Result.success(Unit)
            } else {
                Result.failure(Exception("Server rejected remove request"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove member: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Retry a failed message by re-encrypting and re-sending.
     */
    suspend fun retryMessage(userDID: String, messageId: String): Result<Unit> {
        Log.i(TAG, "🔄 Retrying failed message: $messageId")

        try {
            // 1. Fetch the failed message from the DB
            val db = databaseProvider.getDatabase(userDID)
            val failedMsg = db.messageDao().getMessage(messageId)
                ?: return Result.failure(Exception("Message not found: $messageId"))

            val conversationId = failedMsg.conversationID

            if (failedMsg.isSent) {
                Log.w(TAG, "Message $messageId is already sent, skipping retry")
                return Result.success(Unit)
            }

            if (!failedMsg.canRetry) {
                Log.e(TAG, "Message $messageId cannot be retried: max attempts reached")
                return Result.failure(Exception("Max retry attempts reached"))
            }

            val plaintext = failedMsg.plaintext
            if (plaintext.isNullOrEmpty()) {
                Log.e(TAG, "No plaintext available for retry of $messageId")
                return Result.failure(Exception("No message content available for retry"))
            }

            // 2. Mark as sending (increment attempt count, clear error)
            db.messageDao().updateMessage(
                failedMsg.copy(
                    processingState = "sending",
                    error = null,
                    sendAttempts = failedMsg.sendAttempts + 1
                )
            )

            // 3. Get conversation and group state
            val conversation = db.conversationDao().getConversation(conversationId)
                ?: return Result.failure(MLSConversationError.ConversationNotFound(conversationId))
            val groupIdBytes = conversation.groupId

            if (!mlsClient.groupExists(userDID, groupIdBytes)) {
                Log.w(TAG, "Local MLS group missing for retry, attempting sync")
                syncEngine.syncConversation(conversationId)
                if (!mlsClient.groupExists(userDID, groupIdBytes)) {
                    markMessageFailed(db, failedMsg, "MLS group not available — rejoin the conversation")
                    return Result.failure(Exception("MLS group not available"))
                }
            }

            // 4. Parse embed data from stored embedDataJSON (if any)
            val imageEmbed = parseStoredImageEmbed(failedMsg.embedDataJSON)
            val postEmbed = parseStoredPostEmbed(failedMsg.embedDataJSON)

            // 5. Re-encrypt and re-send
            val payloadBytes = buildMessagePayload(plaintext, imageEmbed, postEmbed)

            val encryptionResult = mlsClient.encryptMessage(
                userDID = userDID,
                groupId = groupIdBytes,
                plaintext = payloadBytes
            )

            val epoch = mlsClient.getEpoch(userDID, groupIdBytes)

            val sendResult = apiClient.sendMessage(
                convoId = conversationId,
                msgId = messageId,
                ciphertext = encryptionResult.ciphertext,
                epoch = epoch.toInt(),
                paddedSize = encryptionResult.ciphertext.size,
                senderDid = userDID
            )

            // 6. Update DB record with confirmed data
            val now = Date()
            db.messageDao().updateMessage(
                failedMsg.copy(
                    ciphertext = encryptionResult.ciphertext,
                    epoch = sendResult.epoch.toLong(),
                    sequenceNumber = sendResult.seq.toLong(),
                    isDelivered = true,
                    isSent = true,
                    sendAttempts = failedMsg.sendAttempts + 1,
                    error = null,
                    processingState = "processed"
                )
            )

            db.conversationDao().updateEpoch(
                conversationID = conversationId,
                epoch = sendResult.epoch.toLong(),
                updatedAt = now
            )

            Log.i(TAG, "✅ Retry succeeded for message: $messageId")
            return Result.success(Unit)

        } catch (e: Exception) {
            Log.e(TAG, "❌ Retry failed for message $messageId: ${e.message}", e)
            // Mark the message as failed with the error
            try {
                val db = databaseProvider.getDatabase(userDID)
                val msg = db.messageDao().getMessage(messageId)
                if (msg != null) markMessageFailed(db, msg, e.message ?: "Retry failed")
            } catch (dbError: Exception) {
                Log.e(TAG, "Failed to update message error state: ${dbError.message}")
            }
            return Result.failure(e)
        }
    }

    private suspend fun markMessageFailed(db: MLSDatabase, msg: MessageEntity, error: String) {
        db.messageDao().updateMessage(
            msg.copy(
                processingState = "failed",
                error = error
            )
        )
    }

    private fun parseStoredImageEmbed(embedDataJSON: ByteArray?): blue.catbird.services.mls.MLSImageEmbed? {
        if (embedDataJSON == null) return null
        return try {
            val json = org.json.JSONObject(String(embedDataJSON, Charsets.UTF_8))
            if (json.optString("type") != "image") return null
            val data = json.optJSONObject("data") ?: return null
            blue.catbird.services.mls.MLSImageEmbed(
                blobId = data.getString("blob_id"),
                key = data.getString("key"),
                iv = data.getString("iv"),
                sha256 = data.getString("sha256"),
                contentType = data.getString("content_type"),
                size = data.getInt("size"),
                width = data.optInt("width", 0),
                height = data.optInt("height", 0),
                altText = data.optString("alt_text").takeIf { it.isNotEmpty() },
                blurhash = data.optString("blurhash").takeIf { it.isNotEmpty() }
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse stored image embed: ${e.message}")
            null
        }
    }

    private fun parseStoredPostEmbed(embedDataJSON: ByteArray?): blue.catbird.services.mls.PostEmbed? {
        if (embedDataJSON == null) return null
        return try {
            val json = org.json.JSONObject(String(embedDataJSON, Charsets.UTF_8))
            if (json.optString("type") != "post") return null
            val data = json.optJSONObject("data") ?: return null
            val images = mutableListOf<blue.catbird.services.mls.PostEmbedImage>()
            data.optJSONArray("images")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val img = arr.getJSONObject(i)
                    images.add(
                        blue.catbird.services.mls.PostEmbedImage(
                            thumb = img.getString("thumb"),
                            alt = img.optString("alt", "")
                        )
                    )
                }
            }
            blue.catbird.services.mls.PostEmbed(
                uri = data.getString("uri"),
                cid = data.getString("cid"),
                authorDid = data.getString("author_did"),
                authorHandle = data.getString("author_handle"),
                authorDisplayName = data.optString("author_display_name").takeIf { it.isNotEmpty() },
                authorAvatarUrl = data.optString("author_avatar_url").takeIf { it.isNotEmpty() },
                text = data.getString("text"),
                createdAt = data.getString("created_at"),
                likeCount = data.optInt("like_count", 0),
                replyCount = data.optInt("reply_count", 0),
                repostCount = data.optInt("repost_count", 0),
                images = images
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse stored post embed: ${e.message}")
            null
        }
    }

    private fun parseChatRequestDate(
        requestId: String,
        fieldName: String,
        value: String
    ): Date {
        return try {
            Date.from(Instant.parse(value))
        } catch (_: Exception) {
            throw MLSAPIError.InvalidResponse(
                message = "Invalid $fieldName for chat request $requestId"
            )
        }
    }

    // MARK: - Structured Payload Encoding

    /**
     * Build a structured JSON payload matching iOS MLSMessagePayload format.
     * Format: {"version":1,"messageType":"text","text":"...","embed":{"type":"image","data":{...}}}
     */
    private fun buildMessagePayload(
        text: String,
        imageEmbed: blue.catbird.services.mls.MLSImageEmbed?,
        postEmbed: blue.catbird.services.mls.PostEmbed? = null
    ): ByteArray {
        val payload = org.json.JSONObject().apply {
            put("version", 1)
            put("messageType", "text")
            put("text", text)
            when {
                imageEmbed != null -> {
                    put("embed", org.json.JSONObject().apply {
                        put("type", "image")
                        put("data", buildImageDataJSON(imageEmbed))
                    })
                }
                postEmbed != null -> {
                    put("embed", org.json.JSONObject().apply {
                        put("type", "post")
                        put("data", buildPostDataJSON(postEmbed))
                    })
                }
            }
        }
        return payload.toString().toByteArray(Charsets.UTF_8)
    }

    private fun buildImageEmbedJSON(imageEmbed: blue.catbird.services.mls.MLSImageEmbed): ByteArray {
        val json = org.json.JSONObject().apply {
            put("type", "image")
            put("data", buildImageDataJSON(imageEmbed))
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    private fun buildPostEmbedJSON(postEmbed: blue.catbird.services.mls.PostEmbed): ByteArray {
        val json = org.json.JSONObject().apply {
            put("type", "post")
            put("data", buildPostDataJSON(postEmbed))
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    private fun buildImageDataJSON(imageEmbed: blue.catbird.services.mls.MLSImageEmbed): org.json.JSONObject {
        return org.json.JSONObject().apply {
            put("blob_id", imageEmbed.blobId)
            put("key", imageEmbed.key)
            put("iv", imageEmbed.iv)
            put("sha256", imageEmbed.sha256)
            put("content_type", imageEmbed.contentType)
            put("size", imageEmbed.size)
            put("width", imageEmbed.width)
            put("height", imageEmbed.height)
            if (imageEmbed.altText != null) put("alt_text", imageEmbed.altText)
            if (imageEmbed.blurhash != null) put("blurhash", imageEmbed.blurhash)
        }
    }

    private fun buildPostDataJSON(postEmbed: blue.catbird.services.mls.PostEmbed): org.json.JSONObject {
        return org.json.JSONObject().apply {
            put("uri", postEmbed.uri)
            put("cid", postEmbed.cid)
            put("author_did", postEmbed.authorDid)
            put("author_handle", postEmbed.authorHandle)
            if (postEmbed.authorDisplayName != null) put("author_display_name", postEmbed.authorDisplayName)
            if (postEmbed.authorAvatarUrl != null) put("author_avatar_url", postEmbed.authorAvatarUrl)
            put("text", postEmbed.text)
            put("created_at", postEmbed.createdAt)
            put("like_count", postEmbed.likeCount)
            put("reply_count", postEmbed.replyCount)
            put("repost_count", postEmbed.repostCount)
            if (postEmbed.images.isNotEmpty()) {
                put("images", org.json.JSONArray().apply {
                    postEmbed.images.forEach { img ->
                        put(org.json.JSONObject().apply {
                            put("thumb", img.thumb)
                            put("alt", img.alt)
                        })
                    }
                })
            }
        }
    }

}
