package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.PendingMessageEntity

@Dao
interface PendingMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(pending: PendingMessageEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM pending_messages WHERE messageId = :messageId)")
    suspend fun exists(messageId: String): Boolean

    @Query("DELETE FROM pending_messages WHERE messageId = :messageId")
    suspend fun delete(messageId: String)

    @Query("DELETE FROM pending_messages WHERE createdAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
