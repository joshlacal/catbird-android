package blue.catbird.data.local.dao

import androidx.room.*
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for persisting and managing queued outbox mutations.
 */
@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAction(action: OutboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(action: OutboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActions(actions: List<OutboxEntity>)

    @Query(
        """
        SELECT * FROM outbox_actions 
        WHERE ownerDid = :ownerDid 
          AND status IN ('PENDING', 'FAILED_RETRYABLE') 
          AND scheduledAt <= :now 
        ORDER BY createdAt ASC
    """,
    )
    suspend fun getPendingActions(
        ownerDid: String,
        now: Long = System.currentTimeMillis(),
    ): List<OutboxEntity>

    @Query(
        """
        SELECT * FROM outbox_actions 
        WHERE ownerDid = :ownerDid 
          AND status IN ('PENDING', 'FAILED_RETRYABLE') 
          AND scheduledAt <= :now 
        ORDER BY createdAt ASC
    """,
    )
    suspend fun getReadyActions(
        ownerDid: String,
        now: Long = System.currentTimeMillis(),
    ): List<OutboxEntity>

    @Query("SELECT * FROM outbox_actions WHERE ownerDid = :ownerDid ORDER BY createdAt ASC")
    suspend fun getAllActions(ownerDid: String): List<OutboxEntity>

    @Query("SELECT * FROM outbox_actions WHERE ownerDid = :ownerDid ORDER BY createdAt DESC")
    fun observeOutbox(ownerDid: String): Flow<List<OutboxEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM outbox_actions 
        WHERE ownerDid = :ownerDid 
          AND status IN ('PENDING', 'IN_FLIGHT', 'FAILED_RETRYABLE')
    """,
    )
    fun getPendingCountFlow(ownerDid: String): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM outbox_actions 
        WHERE ownerDid = :ownerDid 
          AND status IN ('PENDING', 'IN_FLIGHT', 'FAILED_RETRYABLE')
    """,
    )
    fun observePendingCount(ownerDid: String): Flow<Int>

    @Query(
        """
        UPDATE outbox_actions 
        SET status = :status, errorMessage = :errorMessage, lastAttemptAt = :lastAttemptAt 
        WHERE id = :id
    """,
    )
    suspend fun updateStatus(
        id: String,
        status: OutboxStatus,
        errorMessage: String? = null,
        lastAttemptAt: Long? = System.currentTimeMillis(),
    )

    @Query(
        """
        UPDATE outbox_actions 
        SET status = :status, 
            retryCount = :retryCount, 
            scheduledAt = :scheduledAt, 
            errorMessage = :errorMessage, 
            lastAttemptAt = :lastAttemptAt 
        WHERE id = :id
    """,
    )
    suspend fun updateRetry(
        id: String,
        status: OutboxStatus,
        retryCount: Int,
        scheduledAt: Long,
        errorMessage: String?,
        lastAttemptAt: Long? = System.currentTimeMillis(),
    )

    /**
     * Actions a drain should send now: due PENDING / FAILED_RETRYABLE rows plus any IN_FLIGHT
     * row. Only call while holding the drain mutex: inside it no send is legitimately in flight,
     * so an IN_FLIGHT row was stranded by a drain that died with its process (it keeps its
     * lastAttemptAt so the sender knows the earlier attempt may have landed).
     */
    @Query(
        """
        SELECT * FROM outbox_actions
        WHERE ownerDid = :ownerDid
          AND ((status IN ('PENDING', 'FAILED_RETRYABLE') AND scheduledAt <= :now)
               OR status = 'IN_FLIGHT')
        ORDER BY createdAt ASC
    """,
    )
    suspend fun getDrainableActions(
        ownerDid: String,
        now: Long,
    ): List<OutboxEntity>

    /** Earliest due time of any action still waiting to send, or null when nothing waits. */
    @Query(
        """
        SELECT MIN(scheduledAt) FROM outbox_actions
        WHERE ownerDid = :ownerDid
          AND status IN ('PENDING', 'IN_FLIGHT', 'FAILED_RETRYABLE')
    """,
    )
    suspend fun getEarliestScheduledAt(ownerDid: String): Long?

    @Query("DELETE FROM outbox_actions WHERE id = :id")
    suspend fun deleteAction(id: String)

    @Query("DELETE FROM outbox_actions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM outbox_actions WHERE ownerDid = :ownerDid AND status = 'COMPLETED'")
    suspend fun deleteCompleted(ownerDid: String)

    @Query("DELETE FROM outbox_actions WHERE ownerDid = :ownerDid")
    suspend fun clearOutbox(ownerDid: String)

    @Query("SELECT * FROM outbox_actions WHERE id = :id LIMIT 1")
    suspend fun getActionById(id: String): OutboxEntity?

    @Query("SELECT * FROM outbox_actions WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): OutboxEntity?
}
