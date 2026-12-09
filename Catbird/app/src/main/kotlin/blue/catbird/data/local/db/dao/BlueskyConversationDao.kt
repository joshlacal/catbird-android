package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for cached Bluesky native DM conversations.
 */
@Dao
interface BlueskyConversationDao {

    /**
     * Reactive cache-first read bounded to [limit] rows (default 250, matching the
     * 10-page cache cap in UnifiedChatRepository.refreshBluesky). Uses the composite
     * `(ownerDid, lastActivityAt)` index without a temporary B-tree sort.
     */
    @Query(
        "SELECT * FROM bluesky_conversations WHERE ownerDid = :ownerDid ORDER BY lastActivityAt DESC LIMIT :limit"
    )
    fun getConversations(
        ownerDid: String,
        limit: Int = DEFAULT_CONVERSATIONS_LIMIT,
    ): Flow<List<BlueskyConversationEntity>>

    @Query(
        "SELECT * FROM bluesky_conversations WHERE ownerDid = :ownerDid AND convoId = :convoId LIMIT 1"
    )
    suspend fun getByConvoId(ownerDid: String, convoId: String): BlueskyConversationEntity?

    @Query(
        "SELECT * FROM bluesky_conversations WHERE ownerDid = :ownerDid AND convoId IN (:convoIds)"
    )
    suspend fun getByConvoIds(ownerDid: String, convoIds: List<String>): List<BlueskyConversationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BlueskyConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<BlueskyConversationEntity>)

    @Query("DELETE FROM bluesky_conversations WHERE ownerDid = :ownerDid AND convoId = :convoId")
    suspend fun deleteByConvoId(ownerDid: String, convoId: String)

    @Query("DELETE FROM bluesky_conversations WHERE ownerDid = :ownerDid AND convoId IN (:convoIds)")
    suspend fun deleteByConvoIds(ownerDid: String, convoIds: List<String>)

    @Query("UPDATE bluesky_conversations SET unreadCount = 0 WHERE ownerDid = :ownerDid AND convoId = :convoId")
    suspend fun markAsRead(ownerDid: String, convoId: String)

    @Query("UPDATE bluesky_conversations SET isMuted = :muted WHERE ownerDid = :ownerDid AND convoId = :convoId")
    suspend fun setMuted(ownerDid: String, convoId: String, muted: Boolean)

    @Query("DELETE FROM bluesky_conversations WHERE ownerDid = :ownerDid")
    suspend fun deleteAllForOwner(ownerDid: String)

    /**
     * Commit coalesced chat log mutations (upserts and deletions) in a single atomic
     * Room transaction so downstream [getConversations] collectors emit once per batch.
     */
    @Transaction
    suspend fun applyLogBatch(
        ownerDid: String,
        upserts: List<BlueskyConversationEntity>,
        deleteConvoIds: List<String>,
    ) {
        if (deleteConvoIds.isNotEmpty()) {
            deleteConvoIds.chunked(SQLITE_IN_CHUNK_SIZE).forEach { chunk ->
                deleteByConvoIds(ownerDid, chunk)
            }
        }
        if (upserts.isNotEmpty()) {
            upsertAll(upserts)
        }
    }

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

    companion object {
        const val DEFAULT_CONVERSATIONS_LIMIT = 250
        const val SQLITE_IN_CHUNK_SIZE = 500
    }
}
