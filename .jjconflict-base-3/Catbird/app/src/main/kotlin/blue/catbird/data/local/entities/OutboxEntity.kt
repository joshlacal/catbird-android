package blue.catbird.data.local.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Types of mutations that can be enqueued in the offline outbox.
 */
enum class OutboxActionType {
    CREATE_POST,
    DELETE_POST,
    LIKE_POST,
    UNLIKE_POST,
    REPOST,
    UNREPOST,
    SEND_BSKY_DM,
    SEND_MLS_MESSAGE,
}

/**
 * Execution status of an outbox action.
 */
enum class OutboxStatus {
    PENDING,
    IN_FLIGHT,
    FAILED_RETRYABLE,
    FAILED_TERMINAL,
    COMPLETED,
}

/**
 * Durable Room entity representing a queued mutation (post creation, reply, like, repost,
 * chat message) to be dispatched when network connectivity is available.
 */
@Entity(
    tableName = "outbox_actions",
    indices = [
        Index(value = ["ownerDid", "status", "scheduledAt"]),
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["ownerDid", "createdAt"]),
    ]
)
data class OutboxEntity(
    @PrimaryKey
    val id: String,
    val ownerDid: String,
    val actionType: OutboxActionType,
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val scheduledAt: Long = System.currentTimeMillis(),
    val status: OutboxStatus = OutboxStatus.PENDING,
    val retryCount: Int = 0,
    val lastAttemptAt: Long? = null,
    val idempotencyKey: String,
    val errorMessage: String? = null,
)
