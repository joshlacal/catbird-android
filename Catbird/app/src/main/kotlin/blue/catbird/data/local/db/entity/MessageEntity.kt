package blue.catbird.data.local.db.entity

import blue.catbird.mls.MessageRow
import blue.catbird.mls.MlsSdkManager
import blue.catbird.mls.mlsMessageSummaryText
import blue.catbird.mls.mlsStatusLineFromPayloadJson
import blue.catbird.mls.parseMlsPayload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Date

/**
 * In-memory UI view-model projection for a decrypted MLS message row returned
 * by `CatbirdMlsClient` (Room MLS tables are retired).
 */
data class MessageEntity(
    val messageID: String,
    val currentUserDID: String,
    val conversationID: String,
    val cryptoBindingConversationID: String? = null,
    val senderDID: String,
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
    val statusLine: String? = null,
    val actorDid: String? = null,
    val targetDid: String? = null,
    val readByCount: Int = 0,
    val payloadEncrypted: ByteArray? = null,
    val entryHmac: ByteArray? = null,
    val payloadKeyVersion: Int? = null,
    val isTombstone: Int = 0,
    val deletedAt: Long? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as MessageEntity
        if (messageID != other.messageID) return false
        if (currentUserDID != other.currentUserDID) return false
        if (conversationID != other.conversationID) return false
        if (senderDID != other.senderDID) return false
        if (plaintext != other.plaintext) return false
        if (plaintextExpired != other.plaintextExpired) return false
        return true
    }

    override fun hashCode(): Int {
        var result = messageID.hashCode()
        result = 31 * result + currentUserDID.hashCode()
        result = 31 * result + conversationID.hashCode()
        result = 31 * result + senderDID.hashCode()
        result = 31 * result + (plaintext?.hashCode() ?: 0)
        result = 31 * result + plaintextExpired.hashCode()
        return result
    }

    val hasPlaintext: Boolean
        get() = plaintext != null && !plaintextExpired

    val canRetry: Boolean
        get() = !isSent && sendAttempts < 3

    val displayText: String
        get() =
            when {
                plaintextExpired -> "🔒 Message expired (forward secrecy)"
                plaintext != null -> plaintext
                else -> "[Encrypted]"
            }

    val previewText: String
        get() =
            when {
                plaintextExpired || !hasPlaintext || isTombstone != 0 || deletedAt != null -> displayText
                statusLine != null -> statusLine
                else -> mlsMessageSummaryText(parseMlsPayload(displayText).message)
            }

    companion object {
        fun fromSdkRow(
            row: MessageRow,
            currentUserDid: String,
        ): MessageEntity {
            val contentType =
                runCatching {
                    val obj = Json.parseToJsonElement(row.plaintextJson) as? JsonObject
                    (obj?.get("messageType") as? JsonPrimitive)?.takeIf { it.isString }?.content
                }.getOrNull() ?: "text"
            return MessageEntity(
                messageID = row.messageId,
                currentUserDID = currentUserDid,
                conversationID = row.conversationId,
                senderDID = row.senderDid,
                plaintext = row.plaintextJson,
                contentType = contentType,
                sentAt = Date(row.createdAtMs),
                epoch = row.epoch,
                sequenceNumber = row.seq,
                isDelivered = true,
                isSent = row.isOwn || MlsSdkManager.canonicalDidEquals(row.senderDid, currentUserDid),
                statusLine = mlsStatusLineFromPayloadJson(row.plaintextJson),
            )
        }
    }
}
