package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.di.ApplicationScope
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UnifiedChatRepository @Inject constructor(
    private val mlsSdkManager: MlsSdkManager,
    private val blueskyConversationDao: BlueskyConversationDao,
    private val blueskyRepo: BlueskyConversationRepository,
    private val sessionManager: SessionManager,
    private val currentConvoTracker: CurrentConvoTracker,
    private val unreadCountsHolder: UnreadCountsHolder,
    private val chatEventBus: ChatEventBus,
    @ApplicationScope private val scope: CoroutineScope,
) {

    init {
        scope.launch {
            chatEventBus.events.collect { event ->
                if (event is ChatEventBus.BusEvent.Logs) {
                    onLogBatch(event.entries)
                }
            }
        }
    }

    fun conversations(userDid: String): Flow<List<UnifiedConversation>> {
        val mlsFlow = combine(
            mlsSdkManager.mlsEnabledFlow,
            mlsSdkManager.observeConversationsForOwner(userDid),
        ) { mlsEnabled, list ->
            if (!mlsEnabled) {
                emptyList()
            } else {
                list.filter { it.isActive }
                    .map { convo ->
                        val activeMembers = mlsSdkManager.getActiveMembersSnapshot(convo.conversationID)
                        val latestMsg = mlsSdkManager.peekMessagesSnapshot(convo.conversationID).lastOrNull()
                        val unreadCount = mlsSdkManager.peekMessagesSnapshot(convo.conversationID)
                            .count { !it.isRead && !it.isSent }
                        UnifiedConversation.Mls(
                            id = convo.conversationID,
                            title = convo.title ?: "Conversation",
                            lastMessagePreview = latestMsg?.displayText,
                            lastActivityAt = convo.lastMessageAt?.time ?: convo.createdAt.time,
                            unreadCount = unreadCount,
                            avatarUrl = convo.avatarURL,
                            mutedUntil = convo.mutedUntil,
                            isGroup = activeMembers.size > 2,
                            isActive = convo.isActive,
                            needsRejoin = convo.needsRejoin,
                            memberCount = activeMembers.size,
                        )
                    }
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
     * Reconcile the Bluesky DM cache with the server. Writes through to Room.
     * Pages listConversations (status="accepted") up to 10 pages.
     */
    suspend fun refreshBluesky(fullPagination: Boolean = true): Result<Unit> {
        val userDid = sessionManager.getSession()?.did
            ?: return Result.failure(IllegalStateException("No session DID found"))

        return runCatching {
            val allConvos = mutableListOf<BlueskyConvo>()
            var cursor: String? = null
            var pagesLoaded = 0
            val maxPages = if (fullPagination) 10 else 1

            while (pagesLoaded < maxPages) {
                val result = blueskyRepo.listConversations(
                    cursor = cursor,
                    status = "accepted",
                )
                if (result.isSuccess) {
                    val page = result.getOrThrow()
                    val acceptedOnly = page.conversations.filter { it.status != "request" }
                    allConvos.addAll(acceptedOnly)
                    cursor = page.cursor
                    pagesLoaded++
                    if (cursor == null) break
                } else {
                    throw result.exceptionOrNull() ?: RuntimeException("Failed to fetch page")
                }
            }

            val entities = allConvos.map { it.toEntity(userDid) }
            blueskyConversationDao.replaceAll(userDid, entities)
        }.onFailure {
            Timber.e(it, "UnifiedChatRepository: refreshBluesky failed")
        }
    }

    fun onLogBatch(entries: List<ChatLogEntry>) {
        val userDid = sessionManager.getSession()?.did ?: return
        scope.launch {
            try {
                for (entry in entries) {
                    when (entry) {
                        is ChatLogEntry.MessageCreated -> {
                            val existing = blueskyConversationDao.getByConvoId(userDid, entry.convoId)
                            val shouldIncrement = currentConvoTracker.current.value != entry.convoId
                            if (existing != null) {
                                val updated = existing.copy(
                                    lastMessagePreview = entry.message.text,
                                    lastActivityAt = entry.message.sentAt.time,
                                    unreadCount = if (shouldIncrement) existing.unreadCount + 1 else existing.unreadCount,
                                    updatedAt = System.currentTimeMillis(),
                                )
                                blueskyConversationDao.upsert(updated)
                            } else {
                                blueskyRepo.getConversation(entry.convoId).onSuccess { convo ->
                                    if (convo.status != "request") {
                                        blueskyConversationDao.upsert(convo.toEntity(userDid))
                                    }
                                }
                            }
                        }

                        is ChatLogEntry.ConvoRead -> {
                            blueskyConversationDao.markAsRead(userDid, entry.convoId)
                        }

                        is ChatLogEntry.ConvoLeft -> {
                            blueskyConversationDao.deleteByConvoId(userDid, entry.convoId)
                        }

                        is ChatLogEntry.ConvoMuteChanged -> {
                            blueskyConversationDao.setMuted(userDid, entry.convoId, entry.muted)
                        }

                        is ChatLogEntry.ConvoAccepted,
                        is ChatLogEntry.ConvoBegan -> {
                            blueskyRepo.getConversation(entry.convoId).onSuccess { convo ->
                                if (convo.status != "request") {
                                    blueskyConversationDao.upsert(convo.toEntity(userDid))
                                }
                            }
                        }

                        is ChatLogEntry.MessageDeleted,
                        is ChatLogEntry.ReactionChanged,
                        is ChatLogEntry.Ignored -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "UnifiedChatRepository: failed to apply log batch to conversation cache")
            }
        }
    }

    suspend fun setConvoRead(convoId: String): Result<Unit> {
        val userDid = sessionManager.getSession()?.did
            ?: return Result.failure(IllegalStateException("No session DID"))

        return runCatching {
            blueskyConversationDao.markAsRead(userDid, convoId)
            unreadCountsHolder.optimisticConvoRead("accepted")
            blueskyRepo.updateRead(convoId)
            Unit
        }.onFailure {
            Timber.e(it, "UnifiedChatRepository: setConvoRead failed for $convoId")
        }
    }

    suspend fun leaveBlueskyConvo(convoId: String): Result<Unit> {
        val userDid = sessionManager.getSession()?.did
            ?: return Result.failure(IllegalStateException("No session DID"))

        return runCatching {
            blueskyConversationDao.deleteByConvoId(userDid, convoId)
            blueskyRepo.leaveConversation(convoId)
            Unit
        }.onFailure {
            Timber.e(it, "UnifiedChatRepository: leaveBlueskyConvo failed for $convoId")
        }
    }

    suspend fun setBlueskyMuted(convoId: String, muted: Boolean): Result<Unit> {
        val userDid = sessionManager.getSession()?.did
            ?: return Result.failure(IllegalStateException("No session DID"))

        return runCatching {
            blueskyConversationDao.setMuted(userDid, convoId, muted)
            if (muted) {
                blueskyRepo.muteConversation(convoId)
            } else {
                blueskyRepo.unmuteConversation(convoId)
            }
            Unit
        }.onFailure {
            Timber.e(it, "UnifiedChatRepository: setBlueskyMuted failed for $convoId")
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
