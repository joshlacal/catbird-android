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

    /** Security-state records share the encrypted SQLCipher table but use a
     * reserved id prefix, keeping the ADR-015 migration schema-neutral. */
    @Query("SELECT * FROM pending_messages WHERE conversationId = :conversationId AND messageId LIKE :tenantPrefix || '%'")
    suspend fun getSecurityRecords(conversationId: String, tenantPrefix: String): List<PendingMessageEntity>

    @Query("SELECT * FROM pending_messages WHERE messageId = :id LIMIT 1")
    suspend fun getById(id: String): PendingMessageEntity?

    @Query("DELETE FROM pending_messages WHERE conversationId = :conversationId AND messageId LIKE :tenantPrefix || '%'")
    suspend fun deleteSecurityRecords(conversationId: String, tenantPrefix: String)
}
