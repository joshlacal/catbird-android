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
        AND is_tombstone = 0
        ORDER BY sequenceNumber ASC
    """)
    // Hide tombstones from user-facing reads
    fun getMessages(conversationID: String): Flow<List<MessageEntity>>

    /**
     * Bounded reactive read of the most-recent [limit] messages, newest-first.
     * Callers reverse to chronological order for display. Bounding keeps the
     * conversation-open cost flat: the map + FFI-decrypt work in the ViewModel
     * scales with [limit], not with total history. Use a `loadOlder` path to
     * grow [limit] on demand.
     */
    @Query("""
        SELECT * FROM messages
        WHERE conversationID = :conversationID
        AND is_tombstone = 0
        ORDER BY sequenceNumber DESC
        LIMIT :limit
    """)
    // Hide tombstones from user-facing reads
    fun getRecentMessages(conversationID: String, limit: Int): Flow<List<MessageEntity>>

    /**
     * Get messages with pagination (limit and offset)
     */
    @Query("""
        SELECT * FROM messages
        WHERE conversationID = :conversationID
        AND is_tombstone = 0
        ORDER BY sequenceNumber DESC
        LIMIT :limit OFFSET :offset
    """)
    // Hide tombstones from user-facing reads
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
        AND is_tombstone = 0
        ORDER BY sequenceNumber DESC
        LIMIT 1
    """)
    // Hide tombstones from user-facing reads
    suspend fun getLatestMessage(conversationID: String): MessageEntity?

    /**
     * Walk to the chain tail to seal the next entry's HMAC.
     *
     * Returns the entry HMAC of the most recent message (by sequenceNumber).
     * Walks the entire chain — tombstones MUST NOT be filtered out here,
     * the chain is contiguous and break-on-skip would orphan subsequent
     * entries' HMACs.
     */
    @Query("""
        SELECT entry_hmac FROM messages
        WHERE currentUserDID = :ownerUserDID
          AND COALESCE(cryptoBindingConversationID, conversationID) = :cryptoBindingConversationID
        ORDER BY sequenceNumber DESC
        LIMIT 1
    """)
    suspend fun findLastHmac(
        ownerUserDID: String,
        cryptoBindingConversationID: String,
    ): ByteArray?

    @Query("""
        SELECT * FROM messages
        WHERE conversationID IN (:conversationIDs)
        AND currentUserDID = :ownerUserDID
        AND is_tombstone = 0
        ORDER BY sequenceNumber DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun getMessagesPagedForConversationIDs(
        ownerUserDID: String,
        conversationIDs: List<String>,
        limit: Int,
        offset: Int,
    ): List<MessageEntity>

    /**
     * Check if message exists
     */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE messageID = :messageID)")
    suspend fun messageExists(messageID: String): Boolean

    /**
     * Insert a new message
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIgnore(message: MessageEntity): Long

    /**
     * Insert multiple messages
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMessages(messages: List<MessageEntity>)

    /**
     * Persist a fetched message batch and advance the per-conversation event
     * cursor atomically. If either write fails, Room rolls both back so the
     * next sync replays from the prior cursor.
     */
    @Transaction
    suspend fun insertMessagesAndUpdateLastSyncedSeq(
        messages: List<MessageEntity>,
        ownerUserDID: String,
        conversationID: String,
        lastSyncedSeq: Long,
        updatedAt: java.util.Date,
    ) {
        if (messages.isNotEmpty()) {
            insertMessages(messages)
        }
        val updated = updateConversationLastSyncedSeq(
            ownerUserDID,
            conversationID,
            lastSyncedSeq,
            updatedAt,
        )
        check(updated == 1) { "Conversation cursor owner fence changed during persistence" }
    }

    @Query(
        "UPDATE conversations SET lastSyncedSeq = :lastSyncedSeq, updatedAt = :updatedAt " +
            "WHERE conversationID = :conversationID AND currentUserDID = :ownerUserDID",
    )
    suspend fun updateConversationLastSyncedSeq(
        ownerUserDID: String,
        conversationID: String,
        lastSyncedSeq: Long,
        updatedAt: java.util.Date,
    ): Int

    /**
     * Update an existing message
     */
    @Update
    suspend fun updateMessage(message: MessageEntity)

    /**
     * Soft-delete a message (single-row).
     *
     * Sets is_tombstone = 1 instead of removing the row. The HMAC chain must
     * remain walkable, so the row stays in the table and the encrypted
     * payload + entry HMAC remain intact — only user-facing reads filter
     * tombstones via `is_tombstone = 0`.
     *
     * Signature changed from `@Delete deleteMessage(MessageEntity)` to
     * accept the message ID directly. Callers should pass `entity.messageID`.
     */
    @Query("UPDATE messages SET is_tombstone = 1, deleted_at = :deletedAt WHERE messageID = :messageID")
    suspend fun deleteMessage(messageID: String, deletedAt: Long = System.currentTimeMillis())

    /**
     * Soft-delete a message by ID.
     *
     * See [deleteMessage] for rationale — both are soft-delete writes that
     * preserve the HMAC chain.
     */
    @Query("UPDATE messages SET is_tombstone = 1, deleted_at = :deletedAt WHERE messageID = :messageID")
    suspend fun deleteMessageById(messageID: String, deletedAt: Long = System.currentTimeMillis())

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
    @Query("SELECT COUNT(*) FROM messages WHERE conversationID = :conversationID AND isRead = 0 AND is_tombstone = 0")
    // Hide tombstones from user-facing reads
    suspend fun getUnreadCount(conversationID: String): Int

    /**
     * Get total message count for a conversation
     */
    @Query("SELECT COUNT(*) FROM messages WHERE conversationID = :conversationID AND is_tombstone = 0")
    // Hide tombstones from user-facing reads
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
    @Query("SELECT COUNT(*) FROM messages WHERE isRead = 0 AND is_tombstone = 0")
    // Hide tombstones from user-facing reads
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
