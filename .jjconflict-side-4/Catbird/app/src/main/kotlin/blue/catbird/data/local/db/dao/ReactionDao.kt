package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.ReactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReactionDao {

    @Query("SELECT * FROM reactions WHERE messageId = :messageId ORDER BY createdAt ASC")
    fun getReactionsForMessage(messageId: String): Flow<List<ReactionEntity>>

    @Query("SELECT * FROM reactions WHERE messageId = :messageId ORDER BY createdAt ASC")
    suspend fun getReactionsForMessageSnapshot(messageId: String): List<ReactionEntity>

    @Query("SELECT * FROM reactions WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun getReactionsForConversation(conversationId: String): Flow<List<ReactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReaction(reaction: ReactionEntity)

    @Query("DELETE FROM reactions WHERE messageId = :messageId AND senderDid = :senderDid AND emoji = :emoji")
    suspend fun deleteReaction(messageId: String, senderDid: String, emoji: String)

    @Query("DELETE FROM reactions WHERE conversationId = :conversationId")
    suspend fun deleteAllForConversation(conversationId: String)
}
