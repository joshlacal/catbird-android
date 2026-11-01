package blue.catbird.mls

import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Exception surfaced when an account hits the active MLS device cap.
 */
class DeviceLimitReachedException(message: String) : RuntimeException(message)

/**
 * Thin clean-slate adapter delegating legacy Kotlin [MLSClient] call sites to
 * [MlsSdkManager] (`CatbirdMlsClient`).
 */
@Singleton
class MLSClient @Inject constructor(
    private val sdkManager: MlsSdkManager,
) {
    val isInitialized: Boolean
        get() = sdkManager.clientOrNull() != null

    val isOptedIn: Boolean
        get() = sdkManager.isMlsChatEnabled()

    fun sdkManager(): MlsSdkManager = sdkManager

    suspend fun createConversation(
        memberDids: List<String>,
        title: String? = null,
    ): ConversationEntity = sdkManager.createConversation(memberDids = memberDids, title = title)

    suspend fun addMembers(conversationId: String, dids: List<String>) {
        sdkManager.addMembers(conversationId, dids)
    }

    suspend fun removeMembers(conversationId: String, dids: List<String>) {
        sdkManager.removeMembers(conversationId, dids)
    }

    suspend fun leaveConversation(conversationId: String) {
        sdkManager.leaveConversation(conversationId)
    }

    suspend fun sendMessage(
        conversationId: String,
        text: String,
        replyToMessageId: String? = null,
    ): MessageEntity = sdkManager.sendTextMessage(conversationId, text, replyToMessageId)

    suspend fun sendPayloadJson(
        conversationId: String,
        payloadJson: String,
    ): MessageEntity = sdkManager.sendPayloadJson(conversationId, payloadJson)

    suspend fun updateGroupMetadata(
        conversationId: String,
        title: String?,
        description: String?,
    ) {
        sdkManager.updateGroupMetadata(conversationId, title, description)
    }

    suspend fun isConversationPendingInvitation(conversationId: String): Boolean =
        sdkManager.isConversationPendingInvitation(conversationId)

    suspend fun acceptConversation(conversationId: String) {
        sdkManager.acceptInvitationByConvoOrRequestId(conversationId)
    }

    suspend fun syncNow() {
        sdkManager.refreshStateFromSdk(conversationId = null)
    }

    fun shutdown() {
        sdkManager.closeActiveClient()
    }
}
