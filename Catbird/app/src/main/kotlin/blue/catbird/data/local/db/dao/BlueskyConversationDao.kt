package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for cached Bluesky native DM conversations. See
 * [BlueskyConversationEntity] for why these live in the encrypted MLSDatabase.
 */
@Dao
interface BlueskyConversationDao {

    /**
     * Reactive cache-first read. Ordered newest-first so the merged chat list
     * can paint immediately without waiting on the network.
     */
    @Query(
        "SELECT * FROM bluesky_conversations WHERE ownerDid = :ownerDid ORDER BY lastActivityAt DESC"
    )
    fun getConversations(ownerDid: String): Flow<List<BlueskyConversationEntity>>

    @Query(
        "SELECT * FROM bluesky_conversations WHERE ownerDid = :ownerDid AND convoId = :convoId LIMIT 1"
    )
    suspend fun getByConvoId(ownerDid: String, convoId: String): BlueskyConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BlueskyConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<BlueskyConversationEntity>)

    @Query("DELETE FROM bluesky_conversations WHERE ownerDid = :ownerDid AND convoId = :convoId")
    suspend fun deleteByConvoId(ownerDid: String, convoId: String)

    @Query("UPDATE bluesky_conversations SET unreadCount = 0 WHERE ownerDid = :ownerDid AND convoId = :convoId")
    suspend fun markAsRead(ownerDid: String, convoId: String)

    @Query("UPDATE bluesky_conversations SET isMuted = :muted WHERE ownerDid = :ownerDid AND convoId = :convoId")
    suspend fun setMuted(ownerDid: String, convoId: String, muted: Boolean)

    @Query("DELETE FROM bluesky_conversations WHERE ownerDid = :ownerDid")
    suspend fun deleteAllForOwner(ownerDid: String)

    /**
     * Reconcile the cache with a fresh server page: drop rows that no longer
     * exist server-side, then upsert the current set — atomically, so a reader
     * never observes a partially-cleared list.
     */
    @Transaction
    suspend fun replaceAll(ownerDid: String, items: List<BlueskyConversationEntity>) {
        deleteAllForOwner(ownerDid)
        if (items.isNotEmpty()) {
            upsertAll(items)
        }
    }
}
