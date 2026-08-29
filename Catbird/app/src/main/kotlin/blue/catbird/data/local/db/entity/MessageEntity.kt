package blue.catbird.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import androidx.room.ForeignKey
import java.util.Date

/**
 * Room entity for MLS message storage with plaintext caching
 *
 * Kotlin equivalent of iOS MLSMessageModel
 * Critical for plaintext caching to avoid re-decryption
 */
@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["conversationID"]),
        Index(value = ["cryptoBindingConversationID"]),
        Index(value = ["currentUserDID"]),
        Index(value = ["senderDID"]),
        Index(value = ["epoch"]),
        Index(value = ["sequenceNumber"]),
        Index(value = ["sentAt"])
    ],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["conversationID"],
            childColumns = ["conversationID"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class MessageEntity(
    @PrimaryKey
    val messageID: String,

    val currentUserDID: String,

    val conversationID: String,

    /**
     * Immutable identifier used to derive the field-encryption key and HMAC
     * chain for this row. Null means the pre-v17 binding was [conversationID].
     * Alias retirement changes the routing [conversationID] but first stores
     * the old value here so historical ciphertext remains decryptable.
     */
    val cryptoBindingConversationID: String? = null,

    val senderDID: String,

    /**
     * Legacy-readable plaintext column. Existing rows (pre-v13) and any
     * legacy write paths populate this directly. Starting with v13 the
     * field-level encryption path (see [payloadEncrypted] / [entryHmac])
     * writes plaintext only to memory caches; on-disk plaintext is
     * gradually phased out as new messages flow through the encrypt path.
     */
    val plaintext: String? = null,

    val embedDataJSON: ByteArray? = null,

    val ciphertext: ByteArray? = null,

    val contentType: String = "text",

    val sentAt: Date,

    val epoch: Long,

    val sequenceNumber: Long,

    val authenticatedData: ByteArray? = null,

    val signature: ByteArray? = null,

    val isDelivered: Boolean = false,

    val isRead: Boolean = false,

    val isSent: Boolean = false,

    val sendAttempts: Int = 0,

    val error: String? = null,

    val processingState: String = "delivered",

    val gapBefore: Boolean = false,

    val plaintextExpired: Boolean = false,

    val systemMessageType: String? = null,

    val actorDid: String? = null,

    val targetDid: String? = null,

    val readByCount: Int = 0,

    // ---- v13: Field-level message encryption columns ----
    // These are forward-looking. The encrypt path (Task 14) populates them;
    // pre-Task-14 writes leave them null / 0.
    @ColumnInfo(name = "payload_encrypted") val payloadEncrypted: ByteArray? = null,
    @ColumnInfo(name = "entry_hmac") val entryHmac: ByteArray? = null,
    @ColumnInfo(name = "payload_key_version") val payloadKeyVersion: Int? = null,
    @ColumnInfo(name = "is_tombstone", defaultValue = "0") val isTombstone: Int = 0,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as MessageEntity

        if (messageID != other.messageID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (conversationID != other.conversationID) return false
        if (senderDID != other.senderDID) return false

        return true
    }

    override fun hashCode(): Int {
        var result = messageID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + conversationID.hashCode()
        result = 31 * result + senderDID.hashCode()
        return result
    }

    /**
     * Check if message has plaintext available
     */
    val hasPlaintext: Boolean
        get() = plaintext != null && !plaintextExpired

    /**
     * Check if message can be retried
     */
    val canRetry: Boolean
        get() = !isSent && sendAttempts < 3

    /**
     * Display text (handles expired messages)
     */
    val displayText: String
        get() = when {
            plaintextExpired -> "🔒 Message expired (forward secrecy)"
            plaintext != null -> plaintext
            else -> "[Encrypted]"
        }
}
