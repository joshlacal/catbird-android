package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.SequencerReceiptEntity

/**
 * DAO backing the WS-3 (ADR-009 D8 / E3) sequencer-receipt persistence surfaced
 * through `OrchestratorStorageCallback` (see MLSPlatformLayer). All writes are
 * durable Room/SQLCipher writes so the Rust orchestrator's stage-1
 * sequencer-equivocation detection has the full stored history for a
 * `(conversation, epoch)` across process restart.
 *
 * See [SequencerReceiptEntity] for the composite-key rationale.
 */
@Dao
interface SequencerReceiptDao {

    /**
     * Authenticated receipt rows are immutable. Callers must treat `-1` as a
     * possible idempotent replay, load the exact composite key, and verify the
     * signed content byte-for-byte before accepting it.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(receipt: SequencerReceiptEntity): Long

    @Query(
        """
        SELECT * FROM sequencer_receipts
        WHERE tenantKey = :tenantKey
          AND convoId = :convoId
          AND epoch = :epoch
          AND sequencerTerm = :sequencerTerm
          AND commitHash = :commitHash
        LIMIT 1
        """,
    )
    suspend fun getExact(
        tenantKey: String,
        convoId: String,
        epoch: Int,
        sequencerTerm: Long,
        commitHash: ByteArray,
    ): SequencerReceiptEntity?

    /**
     * All receipts for a conversation, optionally filtered to `epoch >=
     * sinceEpoch`. Mirrors the Rust `get_sequencer_receipts(convo_id,
     * since_epoch)` filter (`since_epoch.is_none_or(|e| receipt.epoch >= e)`).
     */
    @Query(
        """
        SELECT * FROM sequencer_receipts
        WHERE tenantKey = :tenantKey
          AND convoId = :convoId
          AND (:sinceEpoch IS NULL OR epoch >= :sinceEpoch)
        ORDER BY epoch ASC
        """
    )
    suspend fun getByConvo(
        tenantKey: String,
        convoId: String,
        sinceEpoch: Int?,
    ): List<SequencerReceiptEntity>

    /** Delete all receipts for a conversation (called on group reset). */
    @Query("DELETE FROM sequencer_receipts WHERE tenantKey = :tenantKey AND convoId = :convoId")
    suspend fun deleteByConvo(tenantKey: String, convoId: String)
}
