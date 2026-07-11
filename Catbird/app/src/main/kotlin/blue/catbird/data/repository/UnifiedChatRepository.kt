package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.domain.model.UnifiedConversation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UnifiedChatRepository @Inject constructor(
    private val conversationDao: ConversationDao,
    private val blueskyRepo: BlueskyConversationRepository,
    private val sessionManager: SessionManager
) {
    private val _blueskyConversations = MutableStateFlow<List<UnifiedConversation.Bluesky>>(emptyList())
    val blueskyConversations: StateFlow<List<UnifiedConversation.Bluesky>> = _blueskyConversations

    fun conversations(userDid: String): Flow<List<UnifiedConversation>> {
        val mlsFlow = conversationDao.getConversationsWithDetails(userDid)
            .map { list ->
                list.filter { it.conversation.isActive }
                    .map { details ->
                        UnifiedConversation.Mls(
                            id = details.conversation.conversationID,
                            title = details.conversation.title ?: "Conversation",
                            lastMessagePreview = details.lastMessagePreview,
                            lastActivityAt = details.conversation.lastMessageAt?.time ?: details.conversation.createdAt.time,
                            unreadCount = details.unreadCount,
                            avatarUrl = details.conversation.avatarURL,
                            mutedUntil = details.conversation.mutedUntil,
                            isGroup = details.members.size > 2,
                            isActive = details.conversation.isActive,
                            needsRejoin = details.conversation.needsRejoin,
                            memberCount = details.members.size
                        )
                    }
            }

        return combine(mlsFlow, _blueskyConversations) { mlsList, blueskyList ->
            (mlsList + blueskyList).sortedByDescending { it.lastActivityAt }
        }
    }

    suspend fun refreshBluesky(): Result<Unit> {
        val userDid = sessionManager.getSession()?.did
            ?: return Result.failure(IllegalStateException("No session DID found"))

        val result = blueskyRepo.listConversations(cursor = null)
        return if (result.isSuccess) {
            val convoPage = result.getOrThrow()
            // TODO: Support pagination (load next pages using convoPage.cursor)
            val mapped = convoPage.conversations.map { convo ->
                UnifiedConversation.Bluesky(
                    id = convo.id,
                    title = convo.displayName(userDid),
                    lastMessagePreview = convo.lastMessage?.text,
                    lastActivityAt = convo.lastMessage?.sentAt?.time ?: 0L,
                    unreadCount = convo.unreadCount,
                    avatarUrl = convo.otherAvatars(userDid).firstOrNull(),
                    isMuted = convo.muted,
                    convo = convo
                )
            }
            _blueskyConversations.value = mapped
            Result.success(Unit)
        } else {
            Result.failure(result.exceptionOrNull() ?: RuntimeException("Unknown error"))
        }
    }
}
