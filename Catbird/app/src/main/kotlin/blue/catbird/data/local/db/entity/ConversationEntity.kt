package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import java.util.Date

/**
 * Room entity for MLS conversation storage
 *
 * Kotlin equivalent of iOS MLSConversationModel
 * Maps to database table for storing conversation metadata and state
 */
@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["currentUserDID"]),
        Index(value = ["conversationID", "currentUserDID"], unique = true),
        Index(value = ["currentUserDID", "groupId"], unique = true),
        Index(value = ["lastMessageAt"])
    ]
)
data class ConversationEntity(
    @PrimaryKey
    val conversationID: String,

    val currentUserDID: String,

    val groupId: ByteArray,

    val epoch: Long,

    /**
     * Epoch at which this device most recently joined the current MLS group
     * (graft item 8). Distinct from [epoch], which tracks the group's CURRENT
     * epoch and is overwritten on every sync tick.
     *
     * Added to the BASE schema, not via a migration: Android has never been
     * deployed, so there are zero rows to migrate from, and `exportSchema` is
     * false so there is no schema JSON whose hash would need a version bump.
     * A pre-existing local dev database at v16 will fail Room's identity-hash
     * check and must be reinstalled.
     *
     * The trait sentence this satisfies was written against the iOS schema,
     * which has a real `joinEpoch` column that `withJoinInfo` updates ALONE.
     * Aliasing both meanings onto `epoch` satisfied the sentence at the CAS
     * instant but the value was destroyed by the very next sync tick, which
     * is why iOS's pre-reset replay filter
     * (`MLSConversationManager+Messaging.swift:3698` — drop replayed messages
     * with `epoch < joinEpoch`) was unimplementable here.
     *
     * FOLLOW-UP TICKET: consume this in message ingestion. Until the replay
     * filter lands it is a write-only column and Android still processes
     * post-reset replay traffic from the predecessor group.
     */
    val joinEpoch: Long = 0L,

    val title: String? = null,

    val avatarURL: String? = null,

    val createdAt: Date,

    val updatedAt: Date,

    val lastMessageAt: Date? = null,

    val isActive: Boolean = true,

    val needsRejoin: Boolean = false,

    val rejoinRequestedAt: Date? = null,

    val description: String? = null,

    val mutedUntil: Long? = null,

    val lastSyncedSeq: Long = 0L,

    val resetPending: Boolean = false,

    val unrecoverableLocal: Boolean = false,

    val rejoinAttempts: Int = 0,

    val resetGeneration: Int = 0,

    val resetPendingTargetGroupId: String? = null,

    val resetPendingGeneration: Int? = null,

    /** Unix millis when the reset notification was durably observed. */
    val pendingResetNotifiedAtMs: Long? = null,

    /** Exact lowercase Rust `ConversationState::tag()` persisted for restart hydration. */
    val orchestratorState: String? = null,

    /**
     * Layer 3 quarantine flag. Set when the Rust orchestrator emits
     * `OrchestratorEventCallback.onConversationQuarantined` and cleared on
     * `onConversationQuarantineCleared`. Mirrors iOS `isQuarantined`. Persisted
     * for UI-state purposes only — the Rust orchestrator's in-memory tracker
     * rebuilds from the first event after init because the UniFFI
     * `OrchestratorStorageCallback` does not surface `mark_quarantined` /
     * `get_conversation_state` to Kotlin.
     */
    val isQuarantined: Boolean = false,

    /**
     * Snake_case tag matching `QuarantineReason::tag()` in the Rust core
     * (`peer_bad_commit`, `multi_peer_bad_commits`, `repeated_framing_failures`).
     * Only meaningful when `isQuarantined = true`.
     */
    val quarantineReasonTag: String? = null,

    /**
     * Unix-millis when the conversation entered quarantine. Mirrors
     * `FfiQuarantineState.sinceMs`. Only meaningful when `isQuarantined = true`.
     */
    val quarantineSinceMs: Long? = null,

    /**
     * Comma-separated list of suspected peer DIDs (snapshotted from the most
     * recent `onConversationQuarantined` event). Empty string when no peers
     * are attributable (framing-corrupt fallback path).
     */
    val quarantineSuspectedDids: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ConversationEntity

        if (conversationID != other.conversationID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (!groupId.contentEquals(other.groupId)) return false
        if (epoch != other.epoch) return false

        return true
    }

    override fun hashCode(): Int {
        var result = conversationID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + groupId.contentHashCode()
        result = 31 * result + epoch.hashCode()
        return result
    }
}
