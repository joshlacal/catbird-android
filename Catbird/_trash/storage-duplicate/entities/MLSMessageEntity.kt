package blue.catbird.storage.entities

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "mls_messages",
    foreignKeys = [
        ForeignKey(
            entity = MLSConversationEntity::class,
            parentColumns = ["conversationID"],
            childColumns = ["conversationID"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["conversationID", "epoch", "sequenceNumber"], name = "idx_message_conversation_epoch_seq"), // v4 fix
        Index(value = ["timestamp"], name = "idx_message_timestamp", orders = [Index.Order.DESC]),
        Index(value = ["currentUserDID"], name = "idx_message_user"),
        Index(value = ["conversationID", "processingError"], name = "idx_message_processing_error") // v5
    ]
)
data class MLSMessageEntity(
    @PrimaryKey
    @ColumnInfo(name = "messageID")
    val messageId: String,

    @ColumnInfo(name = "currentUserDID")
    val currentUserDid: String,

    @ColumnInfo(name = "conversationID")
    val conversationId: String,

    @ColumnInfo(name = "senderID")
    val senderId: String,

    @ColumnInfo(name = "payloadJSON", typeAffinity = ColumnInfo.BLOB)
    val payloadJson: ByteArray?,

    @ColumnInfo(name = "wireFormat", typeAffinity = ColumnInfo.BLOB)
    val wireFormat: ByteArray?,

    @ColumnInfo(name = "contentType")
    val contentType: String,

    @ColumnInfo(name = "timestamp")
    val timestamp: Long,

    @ColumnInfo(name = "epoch")
    val epoch: Long,

    @ColumnInfo(name = "sequenceNumber")
    val sequenceNumber: Long,

    @ColumnInfo(name = "authenticatedData", typeAffinity = ColumnInfo.BLOB)
    val authenticatedData: ByteArray?,

    @ColumnInfo(name = "signature", typeAffinity = ColumnInfo.BLOB)
    val signature: ByteArray?,

    @ColumnInfo(name = "isDelivered", defaultValue = "0")
    val isDelivered: Boolean,

    @ColumnInfo(name = "isRead", defaultValue = "0")
    val isRead: Boolean,

    @ColumnInfo(name = "isSent", defaultValue = "0")
    val isSent: Boolean,

    @ColumnInfo(name = "sendAttempts", defaultValue = "0")
    val sendAttempts: Int,

    @ColumnInfo(name = "error")
    val error: String?,

    @ColumnInfo(name = "processingState")
    val processingState: String,

    @ColumnInfo(name = "gapBefore", defaultValue = "0")
    val gapBefore: Boolean,

    @ColumnInfo(name = "payloadExpired", defaultValue = "0")
    val payloadExpired: Boolean,

    // Error tracking (v5)
    @ColumnInfo(name = "processingError")
    val processingError: String?,

    @ColumnInfo(name = "processingAttempts", defaultValue = "0")
    val processingAttempts: Int,

    @ColumnInfo(name = "validationFailureReason")
    val validationFailureReason: String?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as MLSMessageEntity

        if (messageId != other.messageId) return false
        if (payloadJson != null) {
            if (other.payloadJson == null) return false
            if (!payloadJson.contentEquals(other.payloadJson)) return false
        } else if (other.payloadJson != null) return false

        return true
    }

    override fun hashCode(): Int {
        var result = messageId.hashCode()
        result = 31 * result + (payloadJson?.contentHashCode() ?: 0)
        return result
    }
}
