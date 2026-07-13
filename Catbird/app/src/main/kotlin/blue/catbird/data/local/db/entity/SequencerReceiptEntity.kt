package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index

/**
 * Durable store for MLS sequencer receipts (ADR-009 D8 / E3).
 *
 * Written through from the Rust orchestrator via the
 * `OrchestratorStorageCallback.storeSequencerReceipt` /
 * `getSequencerReceipts` / `clearSequencerReceipts` seam (see MLSPlatformLayer).
 * Mirrors the FFI record `FfiSequencerReceipt` field-for-field:
 * `(convoId, epoch, sequencerTerm, commitHash, sequencerDid, issuedAt, signature)`.
 *
 * Receipts back the stage-1 sequencer-equivocation check: the orchestrator
 * loads the stored receipts for a `(conversation, epoch)` before storing a new
 * one and fires `onSequencerEquivocation` if two receipts at the same
 * `(conversation, epoch)` carry different commit hashes
 * (`SequencerReceipt::detect_equivocation`).
 *
 * ### Key design
 * The primary key is the composite
 * `(tenantKey, convoId, epoch, sequencerTerm, commitHash)` — NOT
 * `convoId` alone. This is deliberate and MLS-correctness-critical:
 *  - A conversation accumulates one receipt per epoch, so `convoId` alone would
 *    only ever retain a single row and break multi-epoch history.
 *  - Two DIFFERENT commit hashes at the same `(convoId, epoch)` are exactly the
 *    equivocation signal; they must survive as distinct rows so the Rust check
 *    can compare them. A `(convoId, epoch)` key would let the equivocating
 *    receipt REPLACE the honest one and hide the attack.
 *  - Re-storing the SAME receipt (identical bytes, e.g. observed via both
 *    `add_members` and a later `external_commit` at the same epoch) collapses to
 *    one row via `OnConflictStrategy.REPLACE`, giving the idempotent upsert the
 *    orchestrator's `store_sequencer_receipt` seam expects.
 *
 * ByteArray columns (`commitHash`, `signature`) persist as SQLite BLOBs.
 */
@Entity(
    tableName = "sequencer_receipts",
    primaryKeys = ["tenantKey", "convoId", "epoch", "sequencerTerm", "commitHash"],
    indices = [Index(value = ["tenantKey", "convoId"])],
)
data class SequencerReceiptEntity(
    /** SHA-256 of the authenticated account DID; avoids credential-bearing DB keys. */
    val tenantKey: String,
    val convoId: String,
    val epoch: Int,
    /** Raw unsigned-u64 bits stored in SQLite's signed 64-bit INTEGER. */
    val sequencerTerm: Long,
    val commitHash: ByteArray,
    val sequencerDid: String,
    val issuedAt: Long,
    val signature: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as SequencerReceiptEntity

        if (tenantKey != other.tenantKey) return false
        if (convoId != other.convoId) return false
        if (epoch != other.epoch) return false
        if (sequencerTerm != other.sequencerTerm) return false
        if (!commitHash.contentEquals(other.commitHash)) return false
        if (sequencerDid != other.sequencerDid) return false
        if (issuedAt != other.issuedAt) return false
        if (!signature.contentEquals(other.signature)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = tenantKey.hashCode()
        result = 31 * result + convoId.hashCode()
        result = 31 * result + epoch
        result = 31 * result + sequencerTerm.hashCode()
        result = 31 * result + commitHash.contentHashCode()
        result = 31 * result + sequencerDid.hashCode()
        result = 31 * result + issuedAt.hashCode()
        result = 31 * result + signature.contentHashCode()
        return result
    }
}
