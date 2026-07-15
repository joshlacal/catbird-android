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

    /** Security-bearing lookup scoped to the authenticated local account. */
    @Query(
        "SELECT * FROM conversations WHERE conversationID = :conversationID AND currentUserDID = :userDID LIMIT 1"
    )
    suspend fun getConversationForUser(conversationID: String, userDID: String): ConversationEntity?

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

    /** Refresh server metadata while an adopted reset keeps the predecessor MLS mapping. */
    @Query(
        """
        UPDATE conversations
        SET title = :title,
            avatarURL = :avatarURL,
            updatedAt = :updatedAt,
            lastMessageAt = :lastMessageAt,
            description = :description
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun updateConversationServerMetadata(
        conversationID: String,
        userDID: String,
        title: String?,
        avatarURL: String?,
        updatedAt: java.util.Date,
        lastMessageAt: java.util.Date?,
        description: String?,
    ): Int

    /** Publish server mapping only if reset authority has not changed since the read. */
    @Query(
        """
        UPDATE conversations
        SET epoch = :epoch,
            title = :title,
            avatarURL = :avatarURL,
            updatedAt = :updatedAt,
            lastMessageAt = :lastMessageAt,
            description = :description
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND resetPending = 0
          AND lastKnownResetGeneration = :expectedResetGeneration
          AND groupId = :expectedGroupId
          AND groupId = :serverGroupId
        """
    )
    suspend fun updateConversationServerFieldsIfAuthorityUnchanged(
        conversationID: String,
        userDID: String,
        expectedGroupId: ByteArray,
        serverGroupId: ByteArray,
        expectedResetGeneration: Int,
        epoch: Long,
        title: String?,
        avatarURL: String?,
        updatedAt: java.util.Date,
        lastMessageAt: java.util.Date?,
        description: String?,
    ): Int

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
    @Query(
        "UPDATE conversations SET epoch = :epoch, joinEpoch = :epoch, updatedAt = :updatedAt " +
            "WHERE conversationID = :conversationID",
    )
    suspend fun updateJoinEpoch(conversationID: String, epoch: Long, updatedAt: java.util.Date)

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

    /**
     * Persist a payload-free orchestrator state without allowing an unbound,
     * delayed state callback to mask a committed reset or quarantine overlay.
     */
    @Query(
        """
        UPDATE conversations
        SET orchestratorState = CASE
                WHEN resetPending = 1 OR isQuarantined = 1 THEN orchestratorState
                ELSE :state
            END,
            needsRejoin = CASE WHEN resetPending = 1 THEN 1 ELSE :needsRejoin END,
            unrecoverableLocal = CASE
                WHEN resetPending = 1 OR isQuarantined = 1 THEN unrecoverableLocal
                ELSE :failed
            END,
            rejoinAttempts = CASE
                WHEN resetPending = 1 OR :needsRejoin THEN rejoinAttempts
                ELSE 0
            END,
            rejoinRequestedAt = CASE
                WHEN resetPending = 1 OR :needsRejoin THEN rejoinRequestedAt
                ELSE NULL
            END,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun setSimpleOrchestratorStateForUser(
        conversationID: String,
        userDID: String,
        state: String,
        needsRejoin: Boolean,
        failed: Boolean,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    /** Quarantine overlays a possible reset; do not destroy its recovery payload. */
    @Query(
        """
        UPDATE conversations
        SET orchestratorState = 'quarantined',
            isQuarantined = 1,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            needsRejoin = CASE WHEN resetPending = 1 THEN 1 ELSE 0 END,
            unrecoverableLocal = 0,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun setQuarantinedOrchestratorStateForUser(
        conversationID: String,
        userDID: String,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    @Query(
        """
        UPDATE conversations
        SET needsRejoin = 1,
            orchestratorState = CASE
                WHEN resetPending = 1 OR isQuarantined = 1 THEN orchestratorState
                ELSE 'needs_rejoin'
            END,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun markNeedsRejoinForUser(
        conversationID: String,
        userDID: String,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    @Query(
        """
        UPDATE conversations
        SET needsRejoin = CASE WHEN resetPending = 1 THEN 1 ELSE 0 END,
            rejoinRequestedAt = CASE WHEN resetPending = 1 THEN rejoinRequestedAt ELSE NULL END,
            rejoinAttempts = CASE WHEN resetPending = 1 THEN rejoinAttempts ELSE 0 END,
            orchestratorState = CASE
                WHEN orchestratorState = 'needs_rejoin' THEN 'active'
                ELSE orchestratorState
            END,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun clearRejoinForUser(
        conversationID: String,
        userDID: String,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    @Query("UPDATE conversations SET needsRejoin = :needsRejoin, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun markNeedsRejoin(conversationID: String, needsRejoin: Boolean, updatedAt: java.util.Date = java.util.Date())

    /** Atomically publish the complete reset tuple and durable recovery route. */
    @Query(
        """
        UPDATE conversations
        SET resetPending = 1,
            orchestratorState = 'reset_pending',
            pendingNewGroupId = :pendingNewGroupId,
            pendingResetGeneration = :pendingResetGeneration,
            pendingResetNotifiedAtMs = :pendingResetNotifiedAtMs,
            lastKnownResetGeneration = :pendingResetGeneration,
            needsRejoin = 1,
            unrecoverableLocal = 0,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND (
              (
                  resetPending = 0
                  AND pendingNewGroupId IS NULL
                  AND pendingResetGeneration IS NULL
                  AND pendingResetNotifiedAtMs IS NULL
                  AND COALESCE(lastKnownResetGeneration, -1) < :pendingResetGeneration
              )
              OR (
                  resetPending = 1
                  AND pendingNewGroupId IS NOT NULL
                  AND pendingResetGeneration IS NOT NULL
                  AND pendingResetNotifiedAtMs IS NOT NULL
                  AND pendingResetGeneration < :pendingResetGeneration
              )
              OR (
                  resetPending = 1
                  AND pendingNewGroupId = :pendingNewGroupId
                  AND pendingResetGeneration = :pendingResetGeneration
                  AND pendingResetNotifiedAtMs = :pendingResetNotifiedAtMs
              )
          )
        """
    )
    suspend fun setResetPendingForUser(
        conversationID: String,
        userDID: String,
        pendingNewGroupId: String,
        pendingResetGeneration: Int,
        pendingResetNotifiedAtMs: Long,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    /** Atomically replace only the target of one complete committed reset tuple. */
    @Query(
        """
        UPDATE conversations
        SET pendingNewGroupId = :authoritativeNewTarget
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND resetPending = 1
          AND needsRejoin = 1
          AND (
              orchestratorState = 'reset_pending'
              OR (isQuarantined = 1 AND orchestratorState = 'quarantined')
          )
          AND pendingNewGroupId = :expectedOldTarget
          AND pendingResetGeneration = :expectedGeneration
          AND pendingResetNotifiedAtMs IS NOT NULL
          AND lastKnownResetGeneration = :expectedGeneration
        """
    )
    suspend fun adoptResetPendingTargetForUser(
        conversationID: String,
        userDID: String,
        expectedGeneration: Int,
        expectedOldTarget: String,
        authoritativeNewTarget: String,
    ): Int

    @Query("UPDATE conversations SET unrecoverableLocal = :unrecoverable, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun setUnrecoverableLocal(conversationID: String, unrecoverable: Boolean, updatedAt: java.util.Date = java.util.Date())

    @Query("UPDATE conversations SET rejoinAttempts = :attempts, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun setRejoinAttempts(conversationID: String, attempts: Int, updatedAt: java.util.Date = java.util.Date())

    // Layer 3 quarantine — persisted via OrchestratorEventCallback. The
    // orchestrator's in-memory tracker survives across restart by re-emitting
    // events on first relevant message; these columns drive the UI banner so
    // users see "paused" state immediately on relaunch.

    @Query(
        """
        UPDATE conversations
        SET isQuarantined = 1,
            orchestratorState = 'quarantined',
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

    /** Preserve suspected DIDs written by the event callback. */
    @Query(
        """
        UPDATE conversations
        SET isQuarantined = 1,
            orchestratorState = 'quarantined',
            quarantineReasonTag = :reasonTag,
            quarantineSinceMs = :sinceMs,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun setQuarantinedForUser(
        conversationID: String,
        userDID: String,
        reasonTag: String,
        sinceMs: Long,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    @Query(
        """
        UPDATE conversations
        SET isQuarantined = 0,
            orchestratorState = CASE
                WHEN resetPending = 1 THEN 'reset_pending'
                WHEN orchestratorState = 'quarantined' THEN 'active'
                ELSE orchestratorState
            END,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            quarantineSuspectedDids = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
        """
    )
    suspend fun clearQuarantined(conversationID: String, updatedAt: java.util.Date = java.util.Date())

    @Query(
        """
        UPDATE conversations
        SET isQuarantined = 0,
            orchestratorState = CASE
                WHEN resetPending = 1 THEN 'reset_pending'
                WHEN orchestratorState = 'quarantined' THEN 'active'
                ELSE orchestratorState
            END,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            quarantineSuspectedDids = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
        """
    )
    suspend fun clearQuarantinedForUser(
        conversationID: String,
        userDID: String,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID AND resetPending = 1")
    suspend fun getResetPendingConversations(userDID: String): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE currentUserDID = :userDID AND needsRejoin = 1 AND unrecoverableLocal = 0")
    suspend fun getNeedsRejoinConversations(userDID: String): List<ConversationEntity>

    /** Complete exactly one committed reset generation and target. */
    @Query(
        """
        UPDATE conversations
        SET groupId = :newGroupId,
            epoch = :landedEpoch,
            joinEpoch = :landedEpoch,
            resetPending = 0,
            orchestratorState = 'active',
            pendingNewGroupId = NULL,
            pendingResetGeneration = NULL,
            pendingResetNotifiedAtMs = NULL,
            lastKnownResetGeneration = :expectedGeneration,
            needsRejoin = 0,
            rejoinRequestedAt = NULL,
            rejoinAttempts = 0,
            unrecoverableLocal = 0,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND resetPending = 1
          AND isQuarantined = 0
          AND pendingResetGeneration = :expectedGeneration
          AND pendingNewGroupId = :expectedNewGroupId
          AND pendingResetNotifiedAtMs IS NOT NULL
        """
    )
    suspend fun completeResetPendingForUser(
        conversationID: String,
        userDID: String,
        expectedGeneration: Int,
        expectedNewGroupId: String,
        newGroupId: ByteArray,
        landedEpoch: Long,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    /** Clear an exact reset generation for deletion without projecting Active. */
    @Query(
        """
        UPDATE conversations
        SET resetPending = 0,
            orchestratorState = CASE
                WHEN isQuarantined = 1 THEN 'quarantined'
                ELSE 'needs_rejoin'
            END,
            pendingNewGroupId = NULL,
            pendingResetGeneration = NULL,
            pendingResetNotifiedAtMs = NULL,
            lastKnownResetGeneration = :expectedGeneration,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND resetPending = 1
          AND pendingResetGeneration = :expectedGeneration
          AND pendingNewGroupId IS NOT NULL
          AND pendingResetNotifiedAtMs IS NOT NULL
        """
    )
    suspend fun clearResetPendingForDeleteForUser(
        conversationID: String,
        userDID: String,
        expectedGeneration: Int,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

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
