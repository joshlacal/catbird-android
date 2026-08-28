package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.MembershipEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MembershipEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: MembershipEventEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<MembershipEventEntity>)

    @Query("""
        SELECT * FROM membership_events
        WHERE conversationID = :conversationID
        ORDER BY timestamp DESC
        LIMIT :limit
    """)
    fun observeForConversation(
        conversationID: String,
        limit: Int = 200,
    ): Flow<List<MembershipEventEntity>>

    @Query("DELETE FROM membership_events WHERE conversationID = :conversationID")
    suspend fun deleteAllForConversation(conversationID: String)
}
