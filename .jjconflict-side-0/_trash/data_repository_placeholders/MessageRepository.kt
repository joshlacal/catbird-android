package blue.catbird.data.repository

import android.util.Log
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.domain.model.Message
import blue.catbird.domain.model.toDomain
import blue.catbird.domain.model.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Date
import java.util.UUID

/**
 * Repository interface for message data operations
 *
 * Follows the Repository pattern to abstract data sources from ViewModels.
 * Handles message encryption/decryption and plaintext caching.
 */
interface MessageRepository {
    /**
     * Get all messages for a conversation as a reactive Flow
     */
    fun getMessages(convoId: String): Flow<List<Message>>

    /**
     * Get a single message by ID
     */
    suspend fun getMessage(messageId: String): Message?

    /**
     * Send a new message
     * @return Result with message ID on success
     */
    suspend fun sendMessage(
        userDID: String,
        convoId: String,
        text: String
    ): Result<String>

    /**
     * Sync messages from server
     * @param sinceSeq Optional sequence number to sync from
     */
    suspend fun syncMessages(convoId: String, sinceSeq: Long? = null): Result<Unit>

    /**
     * Mark message as read
     */
    suspend fun markAsRead(messageId: String): Result<Unit>

    /**
     * Mark all messages in conversation as read
     */
    suspend fun markAllAsRead(convoId: String): Result<Unit>

    /**
     * Delete a message locally
     */
    suspend fun deleteMessage(messageId: String): Result<Unit>

    /**
     * Retry sending a failed message
     */
    suspend fun retryMessage(messageId: String): Result<Unit>

    /**
     * Decrypt messages that are missing plaintext
     */
    suspend fun decryptPendingMessages(convoId: String): Result<Int>
}

/**
 * Implementation of MessageRepository
 *
 * Dependencies:
 * - MLSDatabase: Local database for message persistence and plaintext caching
 * - MLSConversationManager: MLS encryption/decryption operations (Phase 3/4)
 *
 * Current implementation uses database only. Phase 3/4 will add MLS operations.
 */
class MessageRepositoryImpl(
    private val database: MLSDatabase
    // TODO: Add MLSConversationManager when Phase 3/4 services are ready
) : MessageRepository {

    companion object {
        private const val TAG = "MessageRepository"
    }

    private val messageDao = database.messageDao()
    private val conversationDao = database.conversationDao()

    /**
     * Get all messages for a conversation
     * Returns messages ordered by stable conversation sequence number
     */
    override fun getMessages(convoId: String): Flow<List<Message>> {
        Log.d(TAG, "getMessages for conversation: $convoId")

        return messageDao.getMessages(convoId).map { entities ->
            entities.toDomain()
        }
    }

    /**
     * Get a single message by ID
     */
    override suspend fun getMessage(messageId: String): Message? {
        Log.d(TAG, "getMessage: $messageId")

        return try {
            messageDao.getMessage(messageId)?.toDomain()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get message: ${e.message}", e)
            null
        }
    }

    /**
     * Send a new message
     *
     * Phase 2 (Current): Creates database entry only
     * Phase 3/4 (TODO): Will use MLSConversationManager to encrypt and send
     */
    override suspend fun sendMessage(
        userDID: String,
        convoId: String,
        text: String
    ): Result<String> {
        Log.i(TAG, "sendMessage - user: ${userDID.take(20)}, convo: $convoId [chars=${text.length}]")

        return try {
            val conversation = conversationDao.getConversation(convoId)
            if (conversation == null) {
                Log.e(TAG, "Conversation not found: $convoId")
                return Result.failure(Exception("Conversation not found"))
            }

            // TODO Phase 3/4: Use MLSConversationManager to encrypt message
            // val encryptResult = mlsConversationManager.sendMessage(userDID, convoId, text)

            // For now, create a stub message
            val messageID = UUID.randomUUID().toString()
            val now = Date()

            val message = MessageEntity(
                messageID = messageID,
                currentUserDID = userDID,
                conversationID = convoId,
                senderDID = userDID,
                plaintext = text,
                embedDataJSON = null,
                ciphertext = null, // TODO: Will be populated by MLS encryption
                contentType = "text",
                sentAt = now,
                epoch = conversation.epoch,
                sequenceNumber = 0L, // TODO: Will be assigned by MLS
                authenticatedData = null,
                signature = null,
                isDelivered = false,
                isRead = false,
                isSent = false, // Will be true after server confirms
                sendAttempts = 1,
                error = null,
                processingState = "pending",
                gapBefore = false,
                plaintextExpired = false
            )

            messageDao.insertMessage(message)

            // Update conversation's last message timestamp
            conversationDao.updateLastMessageAt(
                conversationID = convoId,
                timestamp = now,
                updatedAt = now
            )

            Log.i(TAG, "Message created successfully: $messageID")
            Result.success(messageID)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send message: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Sync messages from server
     *
     * Phase 2 (Current): No-op placeholder
     * Phase 3/4 (TODO): Will fetch messages from server and decrypt them
     */
    override suspend fun syncMessages(convoId: String, sinceSeq: Long?): Result<Unit> {
        Log.i(TAG, "syncMessages for conversation: $convoId, sinceSeq: $sinceSeq")

        return try {
            // TODO Phase 3/4: Implement server sync
            // val remoteMessages = mlsAPIClient.fetchMessages(convoId, sinceSeq)
            // for (encryptedMessage in remoteMessages) {
            //     val decrypted = mlsConversationManager.decryptMessage(...)
            //     messageDao.insertMessage(decrypted)
            // }

            Log.d(TAG, "Sync not yet implemented (Phase 3/4)")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync messages: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Mark a message as read
     */
    override suspend fun markAsRead(messageId: String): Result<Unit> {
        Log.d(TAG, "markAsRead: $messageId")

        return try {
            messageDao.markAsRead(messageId)
            Log.d(TAG, "Message marked as read")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to mark message as read: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Mark all messages in a conversation as read
     */
    override suspend fun markAllAsRead(convoId: String): Result<Unit> {
        Log.d(TAG, "markAllAsRead for conversation: $convoId")

        return try {
            messageDao.markAllAsRead(convoId)
            Log.d(TAG, "All messages marked as read")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to mark all messages as read: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Delete a message locally
     */
    override suspend fun deleteMessage(messageId: String): Result<Unit> {
        Log.i(TAG, "deleteMessage: $messageId")

        return try {
            messageDao.deleteMessageById(messageId)
            Log.i(TAG, "Message deleted successfully")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete message: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Retry sending a failed message
     *
     * Phase 2 (Current): Marks as pending for retry
     * Phase 3/4 (TODO): Will re-encrypt and re-send via MLSConversationManager
     */
    override suspend fun retryMessage(messageId: String): Result<Unit> {
        Log.i(TAG, "retryMessage: $messageId")

        return try {
            val message = messageDao.getMessage(messageId)
            if (message == null) {
                Log.e(TAG, "Message not found: $messageId")
                return Result.failure(Exception("Message not found"))
            }

            if (!message.canRetry) {
                Log.e(TAG, "Message cannot be retried: max attempts reached")
                return Result.failure(Exception("Max retry attempts reached"))
            }

            // TODO Phase 3/4: Re-encrypt and send via MLSConversationManager

            // For now, just update the state
            val updated = message.copy(
                processingState = "pending",
                error = null,
                sendAttempts = message.sendAttempts + 1
            )
            messageDao.updateMessage(updated)

            Log.i(TAG, "Message marked for retry")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to retry message: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Decrypt pending messages that are missing plaintext
     *
     * Phase 2 (Current): No-op placeholder
     * Phase 3/4 (TODO): Will use MLSConversationManager to decrypt messages
     *
     * @return Number of messages decrypted
     */
    override suspend fun decryptPendingMessages(convoId: String): Result<Int> {
        Log.i(TAG, "decryptPendingMessages for conversation: $convoId")

        return try {
            val pendingMessages = messageDao.getMessagesNeedingDecryption(convoId)
            Log.d(TAG, "Found ${pendingMessages.size} messages needing decryption")

            // TODO Phase 3/4: Decrypt messages using MLSConversationManager
            // var decryptedCount = 0
            // for (message in pendingMessages) {
            //     try {
            //         val plaintext = mlsConversationManager.decryptMessage(...)
            //         messageDao.updatePlaintext(message.messageID, plaintext, null)
            //         decryptedCount++
            //     } catch (e: Exception) {
            //         Log.e(TAG, "Failed to decrypt message ${message.messageID}: ${e.message}")
            //     }
            // }

            Result.success(0) // Will return actual count in Phase 3/4
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt pending messages: ${e.message}", e)
            Result.failure(e)
        }
    }
}
