package blue.catbird.data.local.db.dao

import androidx.room.*
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.ConversationAliasEntity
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

    @Query(
        "SELECT * FROM conversations " +
            "WHERE currentUserDID = :userDID AND groupId = :groupId " +
            "ORDER BY conversationID",
    )
    suspend fun getConversationsByGroupIdForUser(
        userDID: String,
        groupId: ByteArray,
    ): List<ConversationEntity>

    /**
     * Get conversation by ID as Flow
     */
    @Query("SELECT * FROM conversations WHERE conversationID = :conversationID")
    fun observeConversation(conversationID: String): Flow<ConversationEntity?>

    /**
     * Insert a new conversation
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertConversation(conversation: ConversationEntity)

    /** Identity-bearing inserts must never cascade through REPLACE. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertConversationAbort(conversation: ConversationEntity)

    /**
     * Insert multiple conversations
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertConversations(conversations: List<ConversationEntity>)

    /**
     * Update an existing conversation
     */
    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Update
    suspend fun updateConversationExact(conversation: ConversationEntity): Int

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
     * Graft item 2 (half one): refresh display metadata while an in-flight
     * reset keeps the predecessor MLS mapping.
     *
     * `storage.rs:209` — sync "MUST preserve the durable conversation-to-
     * current-group mapping until strict predecessor deletion succeeds". The
     * server's convo view names the SUCCESSOR group the moment the reset is
     * announced, so the old unconditional writer projected `groupId` (and
     * `epoch`) to the successor before the join had landed. That destroyed the
     * only pointer back to the predecessor group, which the External Commit
     * and the predecessor cleanup both still need. Title/avatar/description
     * are pure display state and are safe to refresh throughout.
     */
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

    /**
     * Graft item 2 (half two): publish the server mapping only if reset
     * authority has not moved since the row was read.
     *
     * The predicate is the CAS: no reset committed, the durable high-water
     * mark is still the one we read, and the stored mapping is still the one
     * we read — plus `groupId = :serverGroupId`, which makes the write a
     * verified no-op rather than a mapping change. A concurrent
     * `markResetPending` between the read and this write therefore matches 0
     * rows and the caller falls back to the metadata-only path.
     */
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
          AND resetGeneration = :expectedResetGeneration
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

    @Query(
        "DELETE FROM conversations " +
            "WHERE conversationID = :conversationID AND currentUserDID = :userDID",
    )
    suspend fun deleteConversationForUser(conversationID: String, userDID: String): Int

    @Query(
        """
        DELETE FROM conversations
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND groupId = :expectedStoredGroupId
          AND epoch = :expectedEpoch
          AND resetGeneration = :expectedResetGeneration
        """,
    )
    suspend fun deleteProjectionIfFenceMatches(
        conversationID: String,
        userDID: String,
        expectedStoredGroupId: ByteArray,
        expectedEpoch: Long,
        expectedResetGeneration: Int,
    ): Int

    @Query(
        """
        UPDATE conversations SET groupId = :newGroupId, updatedAt = :updatedAt
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND groupId = :expectedGroupId
        """,
    )
    suspend fun updateGroupIdIfExact(
        conversationID: String,
        userDID: String,
        expectedGroupId: ByteArray,
        newGroupId: ByteArray,
        updatedAt: java.util.Date,
    ): Int

    /**
     * Update conversation epoch
     */
    /**
     * Graft item 8: record the epoch at which this device joined, and ONLY
     * that. Deliberately does not touch `epoch` — this mirrors iOS's
     * `withJoinInfo`, which updates joinEpoch alone. (Codex wrote both columns
     * here, which reintroduces the aliasing the separate column exists to
     * remove: the next sync tick overwrites `epoch` regardless.)
     */
    @Query(
        "UPDATE conversations SET joinEpoch = :joinEpoch, updatedAt = :updatedAt " +
            "WHERE conversationID = :conversationID",
    )
    suspend fun updateJoinEpoch(conversationID: String, joinEpoch: Long, updatedAt: java.util.Date)

    @Query("UPDATE conversations SET epoch = :epoch, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun updateEpoch(conversationID: String, epoch: Long, updatedAt: java.util.Date)

    @Query(
        "UPDATE conversations SET epoch = :epoch, updatedAt = :updatedAt " +
            "WHERE conversationID = :conversationID AND currentUserDID = :userDID",
    )
    suspend fun updateEpochForUser(
        conversationID: String,
        userDID: String,
        epoch: Long,
        updatedAt: java.util.Date,
    ): Int

    @Query(
        "UPDATE conversations SET joinEpoch = :joinEpoch, updatedAt = :updatedAt " +
            "WHERE conversationID = :conversationID AND currentUserDID = :userDID",
    )
    suspend fun updateJoinEpochForUser(
        conversationID: String,
        userDID: String,
        joinEpoch: Long,
        updatedAt: java.util.Date,
    ): Int

    @Query(
        "UPDATE conversations SET lastMessageAt = :timestamp, updatedAt = :updatedAt " +
            "WHERE conversationID = :conversationID AND currentUserDID = :userDID",
    )
    suspend fun updateLastMessageAtForUser(
        conversationID: String,
        userDID: String,
        timestamp: java.util.Date,
        updatedAt: java.util.Date,
    ): Int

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
     * Persist a payload-free orchestrator state without erasing a committed
     * reset, quarantine overlay, or durable terminal state. Terminal rows need
     * an explicitly verified restore operation before they can become active.
     *
     * The Rust side is the reason this has to be defensive: `engine.rs`
     * `store_conversation_snapshot` writes `Active` straight through on an
     * ordinary refresh, bypassing `project_non_reset_state_locked`. The old
     * unconditional version of this query therefore destroyed the whole reset
     * tuple — the durable authority commit — on the very next sync tick. The
     * storage contract says the authority commit is durable until completion,
     * so a state callback that carries none of the reset payload must not be
     * able to retire it.
     *
     * Every SET is now CASE-guarded on `resetPending = 1 OR isQuarantined = 1`,
     * and the reset/quarantine columns are not touched at all. `needsRejoin` is
     * pinned to 1 while a reset is committed because the reset route IS the
     * durable rejoin route (`storage.rs:202`); quarantine alone does not pin it,
     * since a quarantined row has no rejoin obligation of its own.
     */
    @Query(
        """
        UPDATE conversations
        SET orchestratorState = CASE
                WHEN resetPending = 1 OR isQuarantined = 1 OR orchestratorState IN ('closed', 'device_removed') THEN orchestratorState
                ELSE :state
            END,
            isActive = CASE
                WHEN resetPending = 0 AND isQuarantined = 0
                    AND (orchestratorState IS NULL OR orchestratorState NOT IN ('closed', 'device_removed'))
                    AND :state IN ('closed', 'device_removed') THEN 0
                ELSE isActive
            END,
            needsRejoin = CASE WHEN orchestratorState IN ('closed', 'device_removed') THEN needsRejoin
                WHEN resetPending = 1 THEN 1 ELSE :needsRejoin END,
            unrecoverableLocal = CASE
                WHEN resetPending = 1 OR isQuarantined = 1 OR orchestratorState IN ('closed', 'device_removed') THEN unrecoverableLocal
                ELSE :failed
            END,
            rejoinAttempts = CASE
                WHEN resetPending = 1 OR orchestratorState IN ('closed', 'device_removed') OR :needsRejoin THEN rejoinAttempts
                ELSE 0
            END,
            rejoinRequestedAt = CASE
                WHEN resetPending = 1 OR orchestratorState IN ('closed', 'device_removed') OR :needsRejoin THEN rejoinRequestedAt
                ELSE NULL
            END,
            updatedAt = CASE WHEN orchestratorState IN ('closed', 'device_removed') THEN updatedAt ELSE :updatedAt END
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

    // `setResetOrchestratorStateForUser` deleted (graft item 6): it persisted
    // a payload-free `reset_pending` tag — resetPending = 1 with NULL
    // new-group/generation/notification — which is exactly the partial
    // ResetPending `storage.rs:141` forbids. `MLSPlatformLayer
    // .setConversationState` now no-ops that tag; `setResetPendingForUser` is
    // the only writer of reset authority.

    /**
     * CAS: adopt the server-verified winner of a reset race. The generation and
     * the currently-staged target are both part of the predicate, so a row that
     * moved on (newer generation, different target, or no longer reset-pending)
     * is left untouched and the caller sees 0 rows updated.
     *
     * Clears quarantine too (ruling 2a). Not strictly required — the predicate
     * already demands `resetPending = 1`, so the read-path precedence covers a
     * legacy both-set row here — but this is another point where the row is
     * indisputably under server reset authority, so healing it costs nothing
     * and removes a state the row has no business being in.
     */
    @Query(
        """
        UPDATE conversations
        SET resetPendingTargetGroupId = :authoritativeNewTarget,
            isQuarantined = 0,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            quarantineSuspectedDids = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
          AND resetPending = 1
          AND resetPendingGeneration = :expectedGeneration
          AND resetPendingTargetGroupId = :expectedOldTarget
        """
    )
    suspend fun adoptResetPendingTargetForUser(
        conversationID: String,
        userDID: String,
        expectedGeneration: Int,
        expectedOldTarget: String,
        authoritativeNewTarget: String,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    /**
     * CAS: complete an exact reset generation and target — project the durable
     * group mapping to the new group, set BOTH the current epoch and the join
     * epoch to the authoritative landed MLS epoch (graft item 8 — this is the
     * instant the device joined the successor group, so the two genuinely
     * coincide here), clear the payload, go durably Active, and clear the
     * rejoin flag. A generation or target mismatch updates 0 rows.
     *
     * Also clears quarantine (ruling 2a). Without this the wedge returns
     * through the back door: a legacy both-set row projects `reset_pending`
     * via the read-path precedence, completes adoption here, and would then
     * re-project `quarantined` the instant reset state is cleared — leaving a
     * row that is durably Active by every other column but still quarantined.
     */
    @Query(
        """
        UPDATE conversations
        SET groupId = :newGroupId,
            epoch = :landedEpoch,
            joinEpoch = :landedEpoch,
            resetPending = 0,
            resetPendingTargetGroupId = NULL,
            resetPendingGeneration = NULL,
            pendingResetNotifiedAtMs = NULL,
            orchestratorState = 'active',
            needsRejoin = 0,
            rejoinRequestedAt = NULL,
            rejoinAttempts = 0,
            unrecoverableLocal = 0,
            isQuarantined = 0,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            quarantineSuspectedDids = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
          AND resetPending = 1
          AND resetPendingGeneration = :expectedGeneration
          AND resetPendingTargetGroupId = :expectedNewGroupIdHex
        """
    )
    suspend fun completeResetPendingForUser(
        conversationID: String,
        userDID: String,
        expectedGeneration: Int,
        expectedNewGroupIdHex: String,
        newGroupId: ByteArray,
        landedEpoch: Long,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    /**
     * The read, exact authority checks, predecessor alias, and terminal write
     * share one Room transaction. No key or message table participates.
     * Snapshot group/epoch fence a callback whose preliminary read raced a
     * different local transition; reset target and generation fence authority.
     */
    @Transaction
    suspend fun completeAccountExitForUser(
        conversationID: String,
        userDID: String,
        expectedStoredGroupId: ByteArray,
        expectedStoredEpoch: Long,
        predecessorGroupId: ByteArray,
        expectedGroupIdHex: String,
        terminalGroupId: ByteArray,
        expectedResetGeneration: Int?,
        terminalEpoch: Long,
        terminalState: String,
        updatedAt: java.util.Date = java.util.Date(),
    ): Boolean {
        require(terminalState == "closed" || terminalState == "device_removed")
        require(terminalEpoch in 0..9_007_199_254_740_991L)
        require(expectedResetGeneration == null || expectedResetGeneration > 0)
        require(expectedGroupIdHex.length == 64 && terminalGroupId.size == 32)
        require(expectedGroupIdHex == terminalGroupId.joinToString("") { "%02x".format(it) })
        val current = getConversationForUser(conversationID, userDID) ?: return false
        if (!current.groupId.contentEquals(expectedStoredGroupId) ||
            current.epoch != expectedStoredEpoch
        ) return false
        val hasNoRecoveryWork = !current.resetPending && !current.needsRejoin &&
            !current.isQuarantined && !current.unrecoverableLocal &&
            current.resetPendingTargetGroupId == null && current.resetPendingGeneration == null &&
            current.pendingResetNotifiedAtMs == null && current.rejoinRequestedAt == null &&
            current.rejoinAttempts == 0 && current.quarantineReasonTag == null &&
            current.quarantineSinceMs == null && current.quarantineSuspectedDids == null
        val matchesRetainedGeneration = expectedResetGeneration == null ||
            current.resetGeneration == expectedResetGeneration
        // Closed is permanent even if a legacy overlay masks its tag.
        if (current.orchestratorState == "closed") {
            return terminalState == "closed" && current.epoch == terminalEpoch &&
                predecessorGroupId.contentEquals(terminalGroupId) && !current.isActive &&
                hasNoRecoveryWork && matchesRetainedGeneration
        }
        if (current.resetPending) {
            if (expectedResetGeneration == null ||
                current.resetPendingGeneration != expectedResetGeneration ||
                current.resetPendingTargetGroupId != expectedGroupIdHex ||
                current.pendingResetNotifiedAtMs == null ||
                current.pendingResetNotifiedAtMs < 0 ||
                current.resetGeneration > expectedResetGeneration ||
                (predecessorGroupId.contentEquals(terminalGroupId) && current.epoch > terminalEpoch)
            ) return false
        } else {
            if (current.resetPendingTargetGroupId != null ||
                current.resetPendingGeneration != null ||
                current.pendingResetNotifiedAtMs != null ||
                current.orchestratorState == "reset_pending" ||
                !predecessorGroupId.contentEquals(terminalGroupId)
            ) return false
            if (current.orchestratorState == "device_removed") {
                // This callback follows a freshly verified native acceptance.
                // Local device removal does not imply that the account left:
                // siblings may remain, or a later account close may be accepted.
                if (!matchesRetainedGeneration || terminalEpoch < current.epoch) return false
                if (expectedResetGeneration != null &&
                    (terminalState != "device_removed" || current.epoch != terminalEpoch)
                ) return false
                if (terminalState == "device_removed" && current.epoch == terminalEpoch) {
                    return !current.isActive && hasNoRecoveryWork
                }
            } else {
                // Some(generation) must retire live reset authority. A completed
                // Active reset by itself is not accepted-exit evidence.
                if (expectedResetGeneration != null || terminalEpoch < current.epoch) return false
            }
        }
        if (current.resetPending && !predecessorGroupId.contentEquals(terminalGroupId)) {
            val alias = ConversationAliasEntity(
                ownerUserDID = userDID,
                aliasKind = ConversationAliasEntity.KIND_HISTORICAL,
                aliasID = predecessorGroupId.joinToString("") { "%02x".format(it) },
                canonicalConversationID = conversationID,
                groupId = predecessorGroupId,
                incarnationEpoch = current.epoch,
                resetGeneration = expectedResetGeneration!!,
                retiredAt = updatedAt.time,
            )
            val existing = getAccountExitHistoricalAlias(userDID, alias.aliasID)
            if (existing == null) {
                insertAccountExitHistoricalAlias(alias)
            } else if (existing.canonicalConversationID != conversationID ||
                !existing.groupId.contentEquals(alias.groupId) ||
                existing.incarnationEpoch != alias.incarnationEpoch ||
                existing.resetGeneration != alias.resetGeneration
            ) {
                // Return before updating the row; do not replace historical authority.
                return false
            }
        }
        updateConversation(current.copy(
            groupId = terminalGroupId,
            epoch = terminalEpoch,
            isActive = false,
            resetPending = false,
            resetPendingTargetGroupId = null,
            resetPendingGeneration = null,
            pendingResetNotifiedAtMs = null,
            resetGeneration = maxOf(current.resetGeneration, expectedResetGeneration ?: 0),
            orchestratorState = terminalState,
            needsRejoin = false,
            rejoinRequestedAt = null,
            rejoinAttempts = 0,
            unrecoverableLocal = false,
            isQuarantined = false,
            quarantineReasonTag = null,
            quarantineSinceMs = null,
            quarantineSuspectedDids = null,
            updatedAt = updatedAt,
        ))
        return true
    }

    @Query("""
        SELECT * FROM conversation_aliases
        WHERE ownerUserDID = :userDID AND aliasKind = 'historical' AND aliasID = :aliasID
        LIMIT 1
    """)
    suspend fun getAccountExitHistoricalAlias(userDID: String, aliasID: String): ConversationAliasEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAccountExitHistoricalAlias(alias: ConversationAliasEntity)

    /**
     * CAS: clear an exact reset generation for local deletion WITHOUT
     * projecting Active — the row keeps whatever state tag it has while the
     * delete proceeds. A generation mismatch updates 0 rows.
     *
     * Deliberately does NOT clear quarantine, unlike the other three reset
     * writes (ruling 2a). This path retires reset authority instead of acting
     * on it — the row is on its way out, not being restored to service — and
     * preserving the existing state tag is this query's stated contract. Post-
     * fix, `setResetPendingForUser` has already cleared quarantine before any
     * row can reach here, so the only rows affected are legacy both-set ones
     * that are being deleted anyway.
     */
    @Query(
        """
        UPDATE conversations
        SET resetPending = 0,
            resetPendingTargetGroupId = NULL,
            resetPendingGeneration = NULL,
            pendingResetNotifiedAtMs = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID AND currentUserDID = :userDID
          AND resetPending = 1
          AND resetPendingGeneration = :expectedGeneration
        """
    )
    suspend fun clearResetPendingForDeleteForUser(
        conversationID: String,
        userDID: String,
        expectedGeneration: Int,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    /**
     * Quarantine overlays a possible reset; do not destroy its recovery payload.
     *
     * Graft item 1: `needsRejoin` is preserved while a reset is committed. A
     * quarantine tag arriving after `markResetPending` must not retire the
     * durable rejoin route the reset published, or the row goes quarantined
     * with no way back — the read-path precedence (ruling 2a) would still
     * project `reset_pending`, but the recovery loop reads `needsRejoin`.
     */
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

    /**
     * Graft item 1: a rejoin clear must not retire the rejoin route a committed
     * reset published. Only `completeResetPendingForUser` — the exact
     * generation + target CAS — is allowed to clear rejoin out from under a
     * reset. The state tag was already CASE-guarded on main; the three rejoin
     * columns now are too.
     */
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

    // Deleted (graft items 4-6), all unbound — keyed on conversationID with no
    // tenant predicate, so a stale lookup could mutate another account's row:
    //   markNeedsRejoin      -> markNeedsRejoinForUser
    //   setResetPending x2   -> setResetPendingForUser (monotonic, full tuple)

    /**
     * Lossless reset transition for the FFI storage callback. The owner check
     * is part of the UPDATE so a stale lookup cannot mutate another account's
     * row. Also advances the authoritative observed reset generation.
     *
     * Exits quarantine in the SAME statement that publishes reset authority
     * (Josh's ruling 2a, 2026-08-15: a server reset exits quarantine, durably
     * and atomically). The Rust runtime agrees on policy but not on atomicity —
     * recovery.rs calls `clear_quarantine` as a SEPARATE storage call after
     * `mark_reset_pending`, and only warns if it fails, so a crash or a failed
     * clear between the two leaves a both-set row. Folding the clear in here
     * closes that window, and because same-generation replay re-runs this path,
     * it also self-heals rows already wedged that way.
     *
     * Graft item 3 — this is the one query the graft MERGES rather than
     * replaces. It gains codex's monotonic predicate and durable rejoin route
     * on top of main's ruling-2a quarantine clears:
     *
     *  - `needsRejoin = 1, unrecoverableLocal = 0`: the reset IS the durable
     *    recovery route (`storage.rs:202`). Main published reset authority
     *    without ever arming the flag the recovery loop reads.
     *  - a three-shape monotonic WHERE (`storage.rs:206`, "while rejecting
     *    stale generations"). Main had NO generation predicate at all, so a
     *    late-delivered older generation overwrote a newer committed reset AND
     *    lowered `resetGeneration`, re-arming the reconciler.
     *
     * The three legal shapes, and nothing else:
     *  1. a clean row (no reset committed, no residue) whose durable
     *     high-water mark is strictly below the incoming generation;
     *  2. a fully-committed reset at a strictly OLDER generation — a real
     *     server advance supersedes the staged target;
     *  3. an exact idempotent replay of the same target + generation +
     *     notification instant. Same-generation replay is routine (both the
     *     global and per-convo WS subscriptions deliver it), and keeping it a
     *     matching row is what lets this write self-heal a both-set row.
     *
     * `resetPending` is no longer a parameter: every shape here publishes
     * authority, so it is unconditionally 1. Retirement goes through
     * `completeResetPendingForUser` or `clearResetPendingForDeleteForUser`.
     */
    @Query(
        """
        UPDATE conversations
        SET resetPending = 1,
            orchestratorState = 'reset_pending',
            resetPendingTargetGroupId = :resetPendingTargetGroupId,
            resetPendingGeneration = :resetPendingGeneration,
            pendingResetNotifiedAtMs = :pendingResetNotifiedAtMs,
            resetGeneration = :resetPendingGeneration,
            needsRejoin = 1,
            unrecoverableLocal = 0,
            isQuarantined = 0,
            quarantineReasonTag = NULL,
            quarantineSinceMs = NULL,
            quarantineSuspectedDids = NULL,
            updatedAt = :updatedAt
        WHERE conversationID = :conversationID
          AND currentUserDID = :userDID
          AND (
              (
                  resetPending = 0
                  AND resetPendingTargetGroupId IS NULL
                  AND resetPendingGeneration IS NULL
                  AND pendingResetNotifiedAtMs IS NULL
                  AND COALESCE(resetGeneration, -1) < :resetPendingGeneration
              )
              OR (
                  resetPending = 1
                  AND resetPendingTargetGroupId IS NOT NULL
                  AND resetPendingGeneration IS NOT NULL
                  AND pendingResetNotifiedAtMs IS NOT NULL
                  AND resetPendingGeneration < :resetPendingGeneration
              )
              OR (
                  resetPending = 1
                  AND resetPendingTargetGroupId = :resetPendingTargetGroupId
                  AND resetPendingGeneration = :resetPendingGeneration
                  AND pendingResetNotifiedAtMs = :pendingResetNotifiedAtMs
              )
          )
        """
    )
    suspend fun setResetPendingForUser(
        conversationID: String,
        userDID: String,
        resetPendingTargetGroupId: String,
        resetPendingGeneration: Int,
        pendingResetNotifiedAtMs: Long,
        updatedAt: java.util.Date = java.util.Date(),
    ): Int

    @Query("UPDATE conversations SET unrecoverableLocal = :unrecoverable, updatedAt = :updatedAt WHERE conversationID = :conversationID")
    suspend fun setUnrecoverableLocal(conversationID: String, unrecoverable: Boolean, updatedAt: java.util.Date = java.util.Date())

    // Deleted (graft item 4): setRejoinAttempts and markHealthy. Both were
    // unbound, and markHealthy in particular projected durable Active while
    // wiping the whole reset tuple with no generation predicate at all — a
    // second, weaker authority racing completeResetPendingForUser.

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

    // Deleted (graft items 4-5): clearResetPending, clearResetPendingForUser,
    // setLastKnownResetGeneration, clearResetPendingAt.
    //
    // All four retired reset authority WITHOUT naming the generation they were
    // retiring, so each could erase a newer reset that arrived while a recovery
    // pass was in flight. clearResetPendingAt was the worst of them: it took a
    // generation argument but used it only in the SET clause, never the WHERE.
    // Reset authority is now retired by exactly two exact-CAS writers:
    // completeResetPendingForUser and clearResetPendingForDeleteForUser. The
    // high-water mark is advanced only by setResetPendingForUser and
    // completeResetPendingForUser, and never lowered.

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
