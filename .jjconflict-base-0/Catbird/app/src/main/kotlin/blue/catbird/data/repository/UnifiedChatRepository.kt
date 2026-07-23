package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.UnifiedConversation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UnifiedChatRepository @Inject constructor(
    private val conversationDao: ConversationDao,
    private val blueskyConversationDao: BlueskyConversationDao,
    private val blueskyRepo: BlueskyConversationRepository,
    private val sessionManager: SessionManager
) {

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

        // Cache-first: Bluesky rows are served from Room so a cold start paints
        // last-known conversations immediately; refreshBluesky() reconciles in
        // the background.
        val blueskyFlow = blueskyConversationDao.getConversations(userDid)
            .map { rows -> rows.map { it.toUnified() } }

        return combine(mlsFlow, blueskyFlow) { mlsList, blueskyList ->
            (mlsList + blueskyList).sortedByDescending { it.lastActivityAt }
        }
    }

    /**
     * Reconcile the Bluesky DM cache with the server. Writes through to Room —
     * the list flow reads from Room, so callers never block the UI on this. On
     * failure the previously-cached rows are left untouched.
     */
    suspend fun refreshBluesky(): Result<Unit> {
        val userDid = sessionManager.getSession()?.did
            ?: return Result.failure(IllegalStateException("No session DID found"))

        val result = blueskyRepo.listConversations(cursor = null)
        return if (result.isSuccess) {
            val convoPage = result.getOrThrow()
            // TODO: Support pagination (load next pages using convoPage.cursor)
            val entities = convoPage.conversations.map { it.toEntity(userDid) }
            blueskyConversationDao.replaceAll(userDid, entities)
            Result.success(Unit)
        } else {
            Result.failure(result.exceptionOrNull() ?: RuntimeException("Unknown error"))
        }
    }

    private fun BlueskyConvo.toEntity(userDid: String): BlueskyConversationEntity =
        BlueskyConversationEntity(
            convoId = id,
            ownerDid = userDid,
            title = displayName(userDid),
            lastMessagePreview = lastMessage?.text,
            lastActivityAt = lastMessage?.sentAt?.time ?: 0L,
            unreadCount = unreadCount,
            avatarUrl = otherAvatars(userDid).firstOrNull(),
            isMuted = muted,
            convoJson = BlueskyConvoCache.encode(this),
            updatedAt = System.currentTimeMillis(),
        )

    private fun BlueskyConversationEntity.toUnified(): UnifiedConversation.Bluesky {
        val convo = runCatching { BlueskyConvoCache.decode(convoJson) }
            .onFailure { Timber.w(it, "Failed to decode cached BlueskyConvo $convoId") }
            .getOrNull()
            ?: BlueskyConvo(
                id = convoId,
                rev = "",
                members = emptyList(),
                lastMessage = null,
                unreadCount = unreadCount,
                muted = isMuted,
                status = null,
            )
        return UnifiedConversation.Bluesky(
            id = convoId,
            title = title,
            lastMessagePreview = lastMessagePreview,
            lastActivityAt = lastActivityAt,
            unreadCount = unreadCount,
            avatarUrl = avatarUrl,
            isMuted = isMuted,
            convo = convo,
        )
    }
}
