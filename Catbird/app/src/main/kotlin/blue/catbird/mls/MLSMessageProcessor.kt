package blue.catbird.mls

import blue.catbird.data.local.db.entity.MessageEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thin message send/reaction processor delegating directly to [MlsSdkManager].
 */
@Singleton
class MLSMessageProcessor @Inject constructor(
    private val mlsClient: MLSClient,
) {
    suspend fun sendMessage(
        conversationId: String,
        text: String,
        replyTo: MLSReplyRef? = null,
    ): MessageEntity = mlsClient.sendMessage(
        conversationId = conversationId,
        text = text,
        replyToMessageId = replyTo?.messageId,
    )

    suspend fun sendReaction(
        conversationId: String,
        messageId: String,
        emoji: String,
        remove: Boolean = false,
    ) {
        mlsClient.sdkManager().sendReaction(
            conversationId = conversationId,
            messageId = messageId,
            emoji = emoji,
            remove = remove,
        )
    }

    suspend fun markConversationRead(conversationId: String) {
        mlsClient.sdkManager().markConversationRead(conversationId)
    }
}
