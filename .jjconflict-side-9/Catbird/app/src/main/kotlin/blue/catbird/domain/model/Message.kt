package blue.catbird.domain.model

import java.util.Date

/**
 * Domain model for MLS messages
 *
 * Represents an encrypted message with its metadata and decrypted content.
 * This is the domain layer representation, separate from database entities.
 *
 * Use this model in ViewModels and UI layers instead of MessageEntity.
 */
data class Message(
    val messageID: String,
    val currentUserDID: String,
    val conversationID: String,
    val senderDID: String,
    val plaintext: String?,
    val embedDataJSON: ByteArray?,
    val ciphertext: ByteArray?,
    val contentType: String,
    val sentAt: Date,
    val epoch: Long,
    val sequenceNumber: Long,
    val authenticatedData: ByteArray?,
    val signature: ByteArray?,
    val isDelivered: Boolean,
    val isRead: Boolean,
    val isSent: Boolean,
    val sendAttempts: Int,
    val error: String?,
    val processingState: String,
    val gapBefore: Boolean,
    val plaintextExpired: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as Message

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
            plaintextExpired -> "[Message expired]"
            plaintext != null -> plaintext
            else -> "[Encrypted]"
        }

    /**
     * Check if message is from current user
     */
    fun isFromCurrentUser(): Boolean = senderDID == currentUserDID

    /**
     * Check if message needs decryption
     */
    val needsDecryption: Boolean
        get() = plaintext == null && !plaintextExpired && ciphertext != null

    /**
     * Check if message is in error state
     */
    val isErrored: Boolean
        get() = error != null || processingState == "failed"
}
