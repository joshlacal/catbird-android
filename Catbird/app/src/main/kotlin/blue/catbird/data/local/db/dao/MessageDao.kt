package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for message database operations
 *
 * Critical for plaintext caching to avoid re-decryption
 * Provides reactive queries for real-time message updates
 */
@Dao
interface MessageDao {

    /**
     * Get all messages for a conversation as a Flow
     * Ordered by stable conversation sequence for correct display.
     * MLS epoch is crypto state and can reset when the group rotates.
     */
    @Query("""
        SELECT * FROM messages
        WHERE conversationID = :conversationID
        ORDER BY sequenceNumber ASC
    """)
    fun getMessages(conversationID: String): Flow<List<MessageEntity>>

    /**
     * Get messages with pagination (limit and offset)
     */
    @Query("""
        SELECT * FROM messages
        WHERE conversationID = :conversationID
        ORDER BY sequenceNumber DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun getMessagesPaged(conversationID: String, limit: Int, offset: Int): List<MessageEntity>

    /**
     * Get a specific message by ID
     */
    @Query("SELECT * FROM messages WHERE messageID = :messageID LIMIT 1")
    suspend fun getMessage(messageID: String): MessageEntity?

    /**
     * Get message by ID as Flow
     */
    @Query("SELECT * FROM messages WHERE messageID = :messageID")
    fun observeMessage(messageID: String): Flow<MessageEntity?>

    /**
     * Get latest message for a conversation
     */
    @Query("""
        SELECT * FROM messages
        WHERE conversationID = :conversationID
        ORDER BY sequenceNumber DESC
        LIMIT 1
    """)
    suspend fun getLatestMessage(conversationID: String): MessageEntity?

    /**
     * Check if message exists
     */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE messageID = :messageID)")
    suspend fun messageExists(messageID: String): Boolean

    /**
     * Insert a new message
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    /**
     * Insert multiple messages
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    /**
     * Update an existing message
     */
    @Update
    suspend fun updateMessage(message: MessageEntity)

    /**
     * Delete a message
     */
    @Delete
    suspend fun deleteMessage(message: MessageEntity)

    /**
     * Delete message by ID
     */
    @Query("DELETE FROM messages WHERE messageID = :messageID")
    suspend fun deleteMessageById(messageID: String)

    /**
     * Update message plaintext (critical for caching decrypted content)
     */
    @Query("UPDATE messages SET plaintext = :plaintext, embedDataJSON = :embedDataJSON WHERE messageID = :messageID")
    suspend fun updatePlaintext(messageID: String, plaintext: String?, embedDataJSON: ByteArray?)

    /**
     * Mark message as sent
     */
    @Query("UPDATE messages SET isSent = 1, isDelivered = 1, error = NULL WHERE messageID = :messageID")
    suspend fun markAsSent(messageID: String)

    /**
     * Mark message as read
     */
    @Query("UPDATE messages SET isRead = 1 WHERE messageID = :messageID")
    suspend fun markAsRead(messageID: String)

    /**
     * Mark all messages in conversation as read
     */
    @Query("UPDATE messages SET isRead = 1 WHERE conversationID = :conversationID")
    suspend fun markAllAsRead(conversationID: String)

    /**
     * Update message send error
     */
    @Query("UPDATE messages SET error = :errorMessage, sendAttempts = sendAttempts + 1, processingState = 'failed' WHERE messageID = :messageID")
    suspend fun updateSendError(messageID: String, errorMessage: String)

    /**
     * Mark plaintext as expired (forward secrecy)
     */
    @Query("UPDATE messages SET plaintext = NULL, embedDataJSON = NULL, plaintextExpired = 1 WHERE messageID = :messageID")
    suspend fun expirePlaintext(messageID: String)

    /**
     * Expire all plaintexts older than a certain date
     */
    @Query("UPDATE messages SET plaintext = NULL, embedDataJSON = NULL, plaintextExpired = 1 WHERE sentAt < :expiryDate")
    suspend fun expirePlaintextsOlderThan(expiryDate: java.util.Date)

    /**
     * Get unread message count for a conversation
     */
    @Query("SELECT COUNT(*) FROM messages WHERE conversationID = :conversationID AND isRead = 0")
    suspend fun getUnreadCount(conversationID: String): Int

    /**
     * Get total message count for a conversation
     */
    @Query("SELECT COUNT(*) FROM messages WHERE conversationID = :conversationID")
    suspend fun getMessageCount(conversationID: String): Int

    /**
     * Delete all messages for a conversation
     */
    @Query("DELETE FROM messages WHERE conversationID = :conversationID")
    suspend fun deleteAllMessagesForConversation(conversationID: String)

    /**
     * Delete all messages for a user
     */
    @Query("DELETE FROM messages WHERE currentUserDID = :userDID")
    suspend fun deleteAllMessagesForUser(userDID: String)

    /**
     * Increment read-by count for a message (read receipt received)
     */
    @Query("UPDATE messages SET readByCount = readByCount + 1 WHERE messageID = :messageID")
    suspend fun incrementReadByCount(messageID: String)

    /**
     * Get total unread count across all conversations
     */
    @Query("SELECT COUNT(*) FROM messages WHERE isRead = 0")
    suspend fun getTotalUnreadCount(): Int

    /**
     * Get messages with missing plaintext (need decryption)
     */
    @Query("""
        SELECT * FROM messages
        WHERE conversationID = :conversationID
        AND plaintext IS NULL
        AND plaintextExpired = 0
        ORDER BY sequenceNumber ASC
    """)
    suspend fun getMessagesNeedingDecryption(conversationID: String): List<MessageEntity>
}
