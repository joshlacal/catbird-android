package blue.catbird.data.repository

import android.util.Log
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.domain.model.Conversation
import blue.catbird.domain.model.toDomain
import blue.catbird.domain.model.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.Date
import java.util.UUID

/**
 * Repository interface for conversation data operations
 *
 * Follows the Repository pattern to abstract data sources from ViewModels.
 * Provides reactive Flow-based queries and Result-based mutations.
 */
interface ConversationRepository {
    /**
     * Get all conversations for a user as a reactive Flow
     */
    fun getConversations(userDID: String): Flow<List<Conversation>>

    /**
     * Get active conversations for a user
     */
    fun getActiveConversations(userDID: String): Flow<List<Conversation>>

    /**
     * Get a single conversation by ID
     */
    suspend fun getConversation(convoId: String): Conversation?

    /**
     * Create a new conversation
     * @return Result with conversation ID on success
     */
    suspend fun createConversation(
        userDID: String,
        memberDIDs: List<String>,
        title: String?
    ): Result<String>

    /**
     * Sync conversations from server
     */
    suspend fun syncConversations(userDID: String): Result<Unit>

    /**
     * Delete a conversation locally
     */
    suspend fun deleteConversation(convoId: String): Result<Unit>

    /**
     * Update conversation title
     */
    suspend fun updateConversationTitle(convoId: String, title: String): Result<Unit>

    /**
     * Mark conversation as needing rejoin
     */
    suspend fun markNeedsRejoin(convoId: String): Result<Unit>
}

/**
 * Implementation of ConversationRepository
 *
 * Dependencies:
 * - MLSDatabase: Local database for persistence
 * - MLSConversationManager: MLS group management (Phase 3/4)
 * - MLSAPIClient: Server sync operations (Phase 3/4)
 *
 * Current implementation uses database only. Phase 3/4 will add MLS operations.
 */
class ConversationRepositoryImpl(
    private val database: MLSDatabase
    // TODO: Add MLSConversationManager when Phase 3/4 services are ready
    // TODO: Add MLSAPIClient when Phase 3/4 services are ready
) : ConversationRepository {

    companion object {
        private const val TAG = "ConversationRepository"
    }

    private val conversationDao = database.conversationDao()
    private val memberDao = database.memberDao()
    private val messageDao = database.messageDao()

    /**
     * Get all conversations with members and unread counts
     */
    override fun getConversations(userDID: String): Flow<List<Conversation>> {
        Log.d(TAG, "getConversations for user: ${userDID.take(20)}...")

        return conversationDao.getAllConversations(userDID).map { conversations ->
            conversations.map { entity ->
                enrichConversationWithDetails(entity)
            }
        }
    }

    /**
     * Get active conversations only
     */
    override fun getActiveConversations(userDID: String): Flow<List<Conversation>> {
        Log.d(TAG, "getActiveConversations for user: ${userDID.take(20)}...")

        return conversationDao.getActiveConversations(userDID).map { conversations ->
            conversations.map { entity ->
                enrichConversationWithDetails(entity)
            }
        }
    }

    /**
     * Get a single conversation with full details
     */
    override suspend fun getConversation(convoId: String): Conversation? {
        Log.d(TAG, "getConversation: $convoId")

        return try {
            val entity = conversationDao.getConversation(convoId) ?: return null
            enrichConversationWithDetails(entity)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get conversation: ${e.message}", e)
            null
        }
    }

    /**
     * Create a new conversation
     *
     * Phase 2 (Current): Creates database entry only
     * Phase 3/4 (TODO): Will use MLSConversationManager to create MLS group
     */
    override suspend fun createConversation(
        userDID: String,
        memberDIDs: List<String>,
        title: String?
    ): Result<String> {
        Log.i(TAG, "createConversation - user: ${userDID.take(20)}, members: ${memberDIDs.size}, title: $title")

        return try {
            // TODO Phase 3/4: Use MLSConversationManager to create MLS group
            // val groupId = mlsConversationManager.createGroup(userDID, memberDIDs)

            // For now, create a stub group ID
            val stubGroupId = ByteArray(32) { 0 }
            val conversationID = UUID.randomUUID().toString()
            val now = Date()

            val conversation = ConversationEntity(
                conversationID = conversationID,
                currentUserDID = userDID,
                groupId = stubGroupId,
                epoch = 0L,
                title = title,
                avatarURL = null,
                createdAt = now,
                updatedAt = now,
                lastMessageAt = null,
                isActive = true,
                needsRejoin = false,
                rejoinRequestedAt = null
            )

            conversationDao.insertConversation(conversation)

            Log.i(TAG, "Conversation created successfully: $conversationID")
            Result.success(conversationID)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create conversation: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Sync conversations from server
     *
     * Phase 2 (Current): No-op placeholder
     * Phase 3/4 (TODO): Will use MLSAPIClient to fetch and sync conversations
     */
    override suspend fun syncConversations(userDID: String): Result<Unit> {
        Log.i(TAG, "syncConversations for user: ${userDID.take(20)}...")

        return try {
            // TODO Phase 3/4: Implement server sync
            // val remoteConversations = mlsAPIClient.fetchConversations(userDID)
            // conversationDao.insertConversations(remoteConversations)

            Log.d(TAG, "Sync not yet implemented (Phase 3/4)")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync conversations: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Delete a conversation locally
     */
    override suspend fun deleteConversation(convoId: String): Result<Unit> {
        Log.i(TAG, "deleteConversation: $convoId")

        return try {
            conversationDao.deleteConversationById(convoId)
            Log.i(TAG, "Conversation deleted successfully: $convoId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete conversation: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Update conversation title
     */
    override suspend fun updateConversationTitle(convoId: String, title: String): Result<Unit> {
        Log.i(TAG, "updateConversationTitle: $convoId, title: $title")

        return try {
            val conversation = conversationDao.getConversation(convoId)
            if (conversation != null) {
                val updated = conversation.copy(title = title, updatedAt = Date())
                conversationDao.updateConversation(updated)
                Log.i(TAG, "Conversation title updated successfully")
                Result.success(Unit)
            } else {
                Log.e(TAG, "Conversation not found: $convoId")
                Result.failure(Exception("Conversation not found"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update conversation title: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Mark conversation as needing rejoin (for ratchet state desync recovery)
     */
    override suspend fun markNeedsRejoin(convoId: String): Result<Unit> {
        Log.i(TAG, "markNeedsRejoin: $convoId")

        return try {
            conversationDao.updateRejoinState(
                conversationID = convoId,
                needsRejoin = true,
                requestedAt = Date(),
                updatedAt = Date()
            )
            Log.i(TAG, "Conversation marked as needing rejoin")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to mark conversation for rejoin: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Enrich conversation entity with members and unread count
     */
    private suspend fun enrichConversationWithDetails(entity: ConversationEntity): Conversation {
        val members = memberDao.getActiveMembersList(entity.conversationID).toDomain()
        val unreadCount = messageDao.getUnreadCount(entity.conversationID)

        return entity.toDomain(
            members = members,
            unreadCount = unreadCount
        )
    }
}
