package blue.catbird.storage.daos

import androidx.room.*
import blue.catbird.storage.entities.MLSConversationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MLSConversationDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: MLSConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversations(conversations: List<MLSConversationEntity>)

    @Query("SELECT * FROM mls_conversations WHERE conversationID = :conversationId")
    suspend fun getConversation(conversationId: String): MLSConversationEntity?

    @Query("SELECT * FROM mls_conversations WHERE conversationID = :conversationId")
    fun getConversationFlow(conversationId: String): Flow<MLSConversationEntity?>

    @Query("SELECT * FROM mls_conversations ORDER BY lastMessageAt DESC")
    suspend fun getAllConversations(): List<MLSConversationEntity>

    @Query("SELECT * FROM mls_conversations ORDER BY lastMessageAt DESC")
    fun getAllConversationsFlow(): Flow<List<MLSConversationEntity>>

    @Query("SELECT * FROM mls_conversations WHERE isActive = 1 ORDER BY lastMessageAt DESC")
    fun getActiveConversationsFlow(): Flow<List<MLSConversationEntity>>

    @Transaction
    @Query("""
        SELECT 
            c.*, 
            (SELECT COUNT(*) FROM mls_messages m WHERE m.conversationID = c.conversationID AND m.isRead = 0) as unreadCount
        FROM mls_conversations c
        WHERE c.isActive = 1
        ORDER BY c.lastMessageAt DESC
    """)
    fun getConversationsWithUnreadCountFlow(): Flow<List<blue.catbird.storage.models.ConversationWithUnreadCount>>

    @Update
    suspend fun updateConversation(conversation: MLSConversationEntity)

    @Query("DELETE FROM mls_conversations WHERE conversationID = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("DELETE FROM mls_conversations")
    suspend fun deleteAllConversations()
    
    // Recovery related queries
    @Query("SELECT * FROM mls_conversations WHERE needsRejoin = 1")
    suspend fun getConversationsNeedingRejoin(): List<MLSConversationEntity>

    @Query("UPDATE mls_conversations SET epoch = :epoch, lastActivityAt = :timestamp, updatedAt = :timestamp WHERE conversationID = :conversationId")
    suspend fun updateEpoch(conversationId: String, epoch: Long, timestamp: Long)
}
