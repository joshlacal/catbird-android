package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.EpochKeyEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for epoch key database operations
 *
 * Manages epoch secret storage for cross-epoch message decryption
 * Critical for maintaining message decryption capability across epoch changes
 */
@Dao
interface EpochKeyDao {

    /**
     * Get all epoch keys for a conversation as a Flow
     */
    @Query("SELECT * FROM epoch_keys WHERE conversationID = :conversationID ORDER BY epoch DESC")
    fun getEpochKeys(conversationID: String): Flow<List<EpochKeyEntity>>

    @Query("SELECT * FROM epoch_keys WHERE conversationID = :conversationID ORDER BY epoch DESC")
    suspend fun getEpochKeysList(conversationID: String): List<EpochKeyEntity>

    /**
     * Get all active epoch keys for a conversation
     */
    @Query("SELECT * FROM epoch_keys WHERE conversationID = :conversationID AND isActive = 1 ORDER BY epoch DESC")
    fun getActiveEpochKeys(conversationID: String): Flow<List<EpochKeyEntity>>

    /**
     * Get a specific epoch key by ID
     */
    @Query("SELECT * FROM epoch_keys WHERE epochKeyID = :epochKeyID LIMIT 1")
    suspend fun getEpochKey(epochKeyID: String): EpochKeyEntity?

    /**
     * Get epoch key for a specific epoch
     */
    @Query("SELECT * FROM epoch_keys WHERE conversationID = :conversationID AND epoch = :epoch LIMIT 1")
    suspend fun getEpochKeyForEpoch(conversationID: String, epoch: Long): EpochKeyEntity?

    /**
     * Get latest epoch key for a conversation
     */
    @Query("SELECT * FROM epoch_keys WHERE conversationID = :conversationID ORDER BY epoch DESC LIMIT 1")
    suspend fun getLatestEpochKey(conversationID: String): EpochKeyEntity?

    /**
     * Check if epoch key exists
     */
    @Query("SELECT EXISTS(SELECT 1 FROM epoch_keys WHERE epochKeyID = :epochKeyID)")
    suspend fun epochKeyExists(epochKeyID: String): Boolean

    /**
     * Insert a new epoch key
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpochKey(epochKey: EpochKeyEntity)

    /**
     * Insert multiple epoch keys
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpochKeys(epochKeys: List<EpochKeyEntity>)

    /**
     * Update an existing epoch key
     */
    @Update
    suspend fun updateEpochKey(epochKey: EpochKeyEntity)

    /**
     * Delete an epoch key
     */
    @Delete
    suspend fun deleteEpochKey(epochKey: EpochKeyEntity)

    /**
     * Delete epoch key by ID
     */
    @Query("DELETE FROM epoch_keys WHERE epochKeyID = :epochKeyID")
    suspend fun deleteEpochKeyById(epochKeyID: String)

    @Query(
        """
        UPDATE epoch_keys
        SET conversationID = :canonicalConversationID
        WHERE epochKeyID = :epochKeyID
          AND conversationID = :expectedConversationID
          AND currentUserDID = :ownerUserDID
        """,
    )
    suspend fun moveEpochKeyToCanonical(
        epochKeyID: String,
        expectedConversationID: String,
        ownerUserDID: String,
        canonicalConversationID: String,
    ): Int

    /**
     * Mark epoch key as inactive
     */
    @Query("UPDATE epoch_keys SET isActive = 0 WHERE epochKeyID = :epochKeyID")
    suspend fun markAsInactive(epochKeyID: String)

    /**
     * Delete old epoch keys (keep only N most recent)
     */
    @Query("""
        DELETE FROM epoch_keys
        WHERE conversationID = :conversationID
        AND epochKeyID NOT IN (
            SELECT epochKeyID FROM epoch_keys
            WHERE conversationID = :conversationID
            ORDER BY epoch DESC
            LIMIT :keepCount
        )
    """)
    suspend fun deleteOldEpochKeys(conversationID: String, keepCount: Int)

    /**
     * Delete expired epoch keys
     */
    @Query("DELETE FROM epoch_keys WHERE expiresAt IS NOT NULL AND expiresAt < :currentDate")
    suspend fun deleteExpiredEpochKeys(currentDate: java.util.Date)

    /**
     * Get epoch key count for a conversation
     */
    @Query("SELECT COUNT(*) FROM epoch_keys WHERE conversationID = :conversationID")
    suspend fun getEpochKeyCount(conversationID: String): Int

    /**
     * Get active epoch key count for a conversation
     */
    @Query("SELECT COUNT(*) FROM epoch_keys WHERE conversationID = :conversationID AND isActive = 1")
    suspend fun getActiveEpochKeyCount(conversationID: String): Int

    /**
     * Get epoch keys older than a certain date
     */
    @Query("SELECT * FROM epoch_keys WHERE createdAt < :date ORDER BY epoch DESC")
    suspend fun getEpochKeysOlderThan(date: java.util.Date): List<EpochKeyEntity>

    /**
     * Delete all epoch keys for a conversation
     */
    @Query("DELETE FROM epoch_keys WHERE conversationID = :conversationID")
    suspend fun deleteAllEpochKeysForConversation(conversationID: String)

    /**
     * Delete all epoch keys for a user
     */
    @Query("DELETE FROM epoch_keys WHERE currentUserDID = :userDID")
    suspend fun deleteAllEpochKeysForUser(userDID: String)
}
