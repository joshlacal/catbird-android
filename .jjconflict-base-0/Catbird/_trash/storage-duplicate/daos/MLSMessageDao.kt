package blue.catbird.storage.daos

import androidx.room.*
import blue.catbird.storage.entities.MLSMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MLSMessageDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MLSMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MLSMessageEntity>)

    @Query("SELECT * FROM mls_messages WHERE messageID = :messageId")
    suspend fun getMessage(messageId: String): MLSMessageEntity?

    @Query("SELECT * FROM mls_messages WHERE conversationID = :conversationId ORDER BY timestamp DESC, sequenceNumber DESC")
    suspend fun getMessagesForConversation(conversationId: String): List<MLSMessageEntity>

    @Query("SELECT * FROM mls_messages WHERE conversationID = :conversationId ORDER BY timestamp DESC, sequenceNumber DESC LIMIT :limit OFFSET :offset")
    suspend fun getMessagesForConversationPaged(conversationId: String, limit: Int, offset: Int): List<MLSMessageEntity>

    @Query("SELECT * FROM mls_messages WHERE conversationID = :conversationId ORDER BY timestamp DESC, sequenceNumber DESC LIMIT :limit")
    fun getMessagesForConversationFlow(conversationId: String, limit: Int = 100): Flow<List<MLSMessageEntity>>

    @Query("SELECT * FROM mls_messages WHERE conversationID = :conversationId AND epoch = :epoch ORDER BY sequenceNumber ASC")
    suspend fun getMessagesForEpoch(conversationId: String, epoch: Long): List<MLSMessageEntity>

    @Update
    suspend fun updateMessage(message: MLSMessageEntity)

    @Query("DELETE FROM mls_messages WHERE messageID = :messageId")
    suspend fun deleteMessage(messageId: String)
    
    @Query("DELETE FROM mls_messages WHERE conversationID = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: String)

    // Gap detection / processing state helpers
    @Query("SELECT * FROM mls_messages WHERE conversationID = :conversationId AND gapBefore = 1")
    suspend fun getMessagesWithGaps(conversationId: String): List<MLSMessageEntity>

    @Query("SELECT * FROM mls_messages WHERE processingState = :state")
    suspend fun getMessagesByProcessingState(state: String): List<MLSMessageEntity>

    @Query("SELECT MAX(sequenceNumber) FROM mls_messages WHERE conversationID = :conversationId")
    suspend fun getMaxSequenceNumber(conversationId: String): Long?

    @Query("SELECT * FROM mls_messages WHERE conversationID = :conversationId ORDER BY timestamp DESC, sequenceNumber DESC LIMIT 1")
    suspend fun getLastMessage(conversationId: String): MLSMessageEntity?

    @Query("UPDATE mls_messages SET isRead = 1 WHERE conversationID = :conversationId AND isRead = 0")
    suspend fun markAllMessagesAsRead(conversationId: String)
}
