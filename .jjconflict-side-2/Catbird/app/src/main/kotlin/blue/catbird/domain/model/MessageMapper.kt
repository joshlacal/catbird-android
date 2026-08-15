package blue.catbird.domain.model

import blue.catbird.data.local.db.entity.MessageEntity

/**
 * Extension functions for mapping between MessageEntity and Message domain model
 */

/**
 * Convert MessageEntity to domain Message model
 */
fun MessageEntity.toDomain(): Message {
    return Message(
        messageID = messageID,
        currentUserDID = currentUserDID,
        conversationID = conversationID,
        senderDID = senderDID,
        plaintext = plaintext,
        embedDataJSON = embedDataJSON,
        ciphertext = ciphertext,
        contentType = contentType,
        sentAt = sentAt,
        epoch = epoch,
        sequenceNumber = sequenceNumber,
        authenticatedData = authenticatedData,
        signature = signature,
        isDelivered = isDelivered,
        isRead = isRead,
        isSent = isSent,
        sendAttempts = sendAttempts,
        error = error,
        processingState = processingState,
        gapBefore = gapBefore,
        plaintextExpired = plaintextExpired
    )
}

/**
 * Convert domain Message model to MessageEntity
 */
fun Message.toEntity(): MessageEntity {
    return MessageEntity(
        messageID = messageID,
        currentUserDID = currentUserDID,
        conversationID = conversationID,
        senderDID = senderDID,
        plaintext = plaintext,
        embedDataJSON = embedDataJSON,
        ciphertext = ciphertext,
        contentType = contentType,
        sentAt = sentAt,
        epoch = epoch,
        sequenceNumber = sequenceNumber,
        authenticatedData = authenticatedData,
        signature = signature,
        isDelivered = isDelivered,
        isRead = isRead,
        isSent = isSent,
        sendAttempts = sendAttempts,
        error = error,
        processingState = processingState,
        gapBefore = gapBefore,
        plaintextExpired = plaintextExpired
    )
}

/**
 * Convert list of MessageEntity to list of domain Message models
 */
fun List<MessageEntity>.toDomain(): List<Message> {
    return map { it.toDomain() }
}
