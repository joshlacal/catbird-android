package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for conversation database operations
 *
 * Provides reactive Flow-based queries for UI observation
 * and standard suspend functions for CRUD operations
 */
@Dao
interface ConversationDao {

    @androidx.room.Transaction
    @Query("""
        SELECT c.*,
            (SELECT COUNT(*) FROM messages m WHERE m.conversationID = c.conversationID AND m.isRead = 0 AND m.is_tombstone = 0) as unreadCount,
            (
                SELECT CASE
                    WHEN m.plaintextExpired = 1 THEN 'Message expired'
                    WHEN m.systemMessageType = 'history_boundary.new_member' THEN 'You joined this conversation'
                    WHEN m.systemMessageType = 'history_boundary.device_rejoined' THEN 'Messages before this point aren''t available on this device'
                    WHEN m.plaintext IS NOT NULL THEN m.plaintext
                    WHEN m.payload_encrypted IS NOT NULL THEN '[Encrypted]'
                    ELSE '[Encrypted]'
                END
                FROM messages m
                WHERE m.conversationID = c.conversationID AND m.is_tombstone = 0
                ORDER BY m.sequenceNumber DESC
                LIMIT 1
            ) as lastMessagePreview
        FROM conversations c
        WHERE c.currentUserDID = :userDID
        ORDER BY c.lastMessageAt DESC
    """)
    fun getConversationsWithDetails(userDID: String): kotlinx.coroutines.flow.Flow<List<blue.catbird.data.local.db.model.ConversationWithUnreadCount>>


    /**
     * Get all conversations for a user as a Flow
     * Automatically updates when data changes
     */
    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID ORDER BY lastMessageAt DESC")
    fun getAllConversations(userDID: String): Flow<List<ConversationEntity>>

    /**
     * Get all conversations for a user as a List (suspend)
     */
    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID ORDER BY lastMessageAt DESC")
    suspend fun getAllConversationsList(userDID: String): List<ConversationEntity>

    /**
     * Get all active conversations for a user
     */
    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID AND isActive = 1 ORDER BY lastMessageAt DESC")
    fun getActiveConversations(userDID: String): Flow<List<ConversationEntity>>

    /**
     * Get a specific conversation by ID
     */
    @Query("SELECT * FROM conversations WHERE conversationID = :conversationID LIMIT 1")
    suspend fun getConversation(conversationID: String): ConversationEntity?

    /**
     * Get conversation by group ID
     */
    @Query("SELECT * FROM conversations WHERE groupId = :groupId LIMIT 1")
    suspend fun getConversationByGroupId(groupId: ByteArray): ConversationEntity?

    /**
     * Get conversation by ID as Flow
     */
    @Query("SELECT * FROM conversations WHERE conversationID = :conversationID")
    fun observeConversation(conversationID: String): Flow<ConversationEntity?>

    /**
     * Insert a new conversation
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity)

    /**
     * Insert multiple conversations
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversations(conversations: List<ConversationEntity>)

    /**
     * Update an existing conversation
     */
    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    /**
     * Update only server-managed fields for an existing conversation.
     *
     * This intentionally preserves local recovery and client-only state such as
     * needsRejoin, rejoinRequestedAt, mutedUntil, and lastSyncedSeq.
     */
    @Query(
        """
        UPDATE conversations
        SET groupId = :groupId,
            epoch = :epoch,
            title = :title,
            avatarURL = :avatarURL,
            updatedAt = :updatedAt,
            lastMessageAt = :lastMessageAt,
            description = :description
        WHERE conversationID = :conversationID
        """
    )
    suspend fun updateConversationServerFields(
        conversationID: String,
        groupId: ByteArray,
        epoch: Long,
        title: String?,
        avatarURL: String?,
        updatedAt: java.util.Date,
        lastMessageAt: java.util.Date?,
        description: String?
    )

    /**
     * Delete a conversation
     */
    @Delete
    suspend fun deleteConversation(conversation: ConversationEntity)

    /**
     * Delete conversation by ID
     */
    @Query("DELETE FROM conversations WHERE conversationID = :conversationID")
    suspend fun deleteConversationById(conversationID: String)

    /**
     * Update conversation epoch
     */
    @Query("UPDATE conversations SET epoch = :epoch, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateEpoch(conversationID: String, epoch: Long, updatedAt: java.util.Date)

    @Query("UPDATE conversations SET lastSyncedSeq = :lastSyncedSeq, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateLastSyncedSeq(
        conversationID: String,
        lastSyncedSeq: Long,
        updatedAt: java.util.Date
    )

    /**
     * Update last message timestamp
     */
    @Query("UPDATE conversations SET lastMessageAt = :timestamp, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateLastMessageAt(conversationID: String, timestamp: java.util.Date, updatedAt: java.util.Date)

    /**
     * Mark conversation as needing rejoin
     */
    @Query("UPDATE conversations SET needsRejoin = :needsRejoin, rejoinRequestedAt = :requestedAt, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateRejoinState(
        conversationID: String,
        needsRejoin: Boolean,
        requestedAt: java.util.Date?,
        updatedAt: java.util.Date
    )

    /**
     * Update conversation active status
     */
    @Query("UPDATE conversations SET isActive = :isActive, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateActiveStatus(conversationID: String, isActive: Boolean, updatedAt: java.util.Date)

    /**
     * Delete all conversations for a user
     */
    @Query("DELETE FROM conversations WHERE currentUserDID = :userDID")
    suspend fun deleteAllConversationsForUser(userDID: String)

    /**
     * Get conversation count for a user
     */
    @Query("SELECT COUNT(*) FROM conversations WHERE currentUserDID = :userDID")
    suspend fun getConversationCount(userDID: String): Int

    /**
     * Get active conversation count for a user
     */
    @Query("SELECT COUNT(*) FROM conversations WHERE currentUserDID = :userDID AND isActive = 1")
    suspend fun getActiveConversationCount(userDID: String): Int
    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateTitle(conversationID: String, title: String, updatedAt: java.util.Date)

    @Query("UPDATE conversations SET description = :description, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateDescription(conversationID: String, description: String, updatedAt: java.util.Date)

    @Query("UPDATE conversations SET mutedUntil = :mutedUntil WHERE conversationID = :conversationID")
    suspend fun updateMutedUntil(conversationID: String, mutedUntil: Long?)

    @Query("SELECT mutedUntil FROM conversations WHERE conversationID = :conversationID")
    suspend fun getMutedUntil(conversationID: String): Long?

    // Recovery state queries (spec §8.1)

    @Query("UPDATE conversations SET needsRejoin = :needsRejoin, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun markNeedsRejoin(conversationID: String, needsRejoin: Boolean, updatedAt: java.util.Date = java.util.Date())

    @Query(
        """
        UPDATE conversations
        SET resetPending = :resetPending,
            pendingNewGroupId = NULL,
            pendingResetGeneration = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun setResetPending(conversationID: String, resetPending: Boolean, updatedAt: java.util.Date = java.util.Date())

    /**
     * Flip resetPending and persist the new group_id + reset_generation that the
     * server announced via `groupResetEvent`. The recovery loop reads
     * `pendingNewGroupId` to drive the External Commit instead of the
     * now-tombstoned `groupId` column.
     */
    @Query(
        """
        UPDATE conversations
        SET resetPending = :resetPending,
            pendingNewGroupId = :pendingNewGroupId,
            pendingResetGeneration = :pendingResetGeneration,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun setResetPending(
        conversationID: String,
        resetPending: Boolean,
        pendingNewGroupId: String?,
        pendingResetGeneration: Int?,
        updatedAt: java.util.Date = java.util.Date(),
    )

    @Query("UPDATE conversations SET unrecoverableLocal = :unrecoverable, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun setUnrecoverableLocal(conversationID: String, unrecoverable: Boolean, updatedAt: java.util.Date = java.util.Date())

    @Query("UPDATE conversations SET rejoinAttempts = :attempts, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun setRejoinAttempts(conversationID: String, attempts: Int, updatedAt: java.util.Date = java.util.Date())

    @Query(
        """
        UPDATE conversations
        SET needsRejoin = 0,
            resetPending = 0,
            pendingNewGroupId = NULL,
            pendingResetGeneration = NULL,
            unrecoverableLocal = 0,
            rejoinAttempts = 0,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun markHealthy(conversationID: String, updatedAt: java.util.Date = java.util.Date())

    // Layer 3 quarantine — persisted via OrchestratorEventCallback. The
    // orchestrator's in-memory tracker survives across restart by re-emitting
    // events on first relevant message; these columns drive the UI banner so
    // users see "paused" state immediately on relaunch.

    @Query(
        """
        UPDATE conversations
        SET isQuarantined = 1,
            quarantineReasonTag = :reasonTag,
            quarantineSinceMs = :sinceMs,
            quarantineSuspectedDids = :suspectedDidsCsv,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun setQuarantined(
        conversationID: String,
        reasonTag: String,
        sinceMs: Long,
        suspectedDidsCsv: String?,
        updatedAt: java.util.Date = java.util.Date(),
    )

    @Query(
        """
        UPDATE conversations
        SET isQuarantined = 0,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            quarantineSuspectedDids = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun clearQuarantined(conversationID: String, updatedAt: java.util.Date = java.util.Date())

    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID AND resetPending = 1")
    suspend fun getResetPendingConversations(userDID: String): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID AND needsRejoin = 1 AND unrecoverableLocal = 0")
    suspend fun getNeedsRejoinConversations(userDID: String): List<ConversationEntity>

    @Query(
        """
        UPDATE conversations
        SET resetPending = 0,
            pendingNewGroupId = NULL,
            pendingResetGeneration = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun clearResetPending(conversationID: String, updatedAt: java.util.Date = java.util.Date())

    /**
     * Persist the server's reset generation after we've observed it. Called by
     * the reconciler both when bumping a generation (with optional resetPending
     * flip) and by the recovery path after a successful rejoin so we don't
     * re-flag on the next sync pass.
     */
    @Query("UPDATE conversations SET lastKnownResetGeneration = :generation, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun setLastKnownResetGeneration(
        conversationID: String,
        generation: Int,
        updatedAt: java.util.Date = java.util.Date(),
    )

    /**
     * Clear resetPending AND persist the matched server generation in one shot.
     * Used after a successful recovery pass — prevents the next reconciler tick
     * from re-flagging RESET_PENDING against an already-processed generation.
     */
    @Query(
        """
        UPDATE conversations
        SET resetPending = 0,
            pendingNewGroupId = NULL,
            pendingResetGeneration = NULL,
            lastKnownResetGeneration = :generation,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun clearResetPendingAt(
        conversationID: String,
        generation: Int,
        updatedAt: java.util.Date = java.util.Date(),
    )

    /**
     * Get all conversation IDs (for orphan detection during sync reconciliation).
     */
    @Query("SELECT conversationID FROM conversations WHERE isActive = 1")
    suspend fun getAllActiveConversationIds(): List<String>

    /**
     * Soft-delete: mark a conversation as inactive (stale local conversation not on server).
     */
    @Query("UPDATE conversations SET isActive = 0, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun markInactive(conversationID: String, updatedAt: java.util.Date = java.util.Date())
}
