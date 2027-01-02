package blue.catbird.data.repository

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.chat.ChatEventBus
import blue.catbird.data.chat.CurrentConvoTracker
import blue.catbird.data.chat.UnreadCountsHolder
import blue.catbird.data.local.db.dao.BlueskyConversationDao
import blue.catbird.data.local.db.entity.BlueskyConversationEntity
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.BlueskyConvo
import blue.catbird.domain.model.ChatLogEntry
import blue.catbird.domain.model.UnifiedConversation
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UnifiedChatRepository
    @Inject
    constructor(
        private val mlsSdkManager: MlsSdkManager,
        private val blueskyConversationDao: BlueskyConversationDao,
        private val blueskyRepo: BlueskyConversationRepository,
        private val sessionManager: SessionManager,
        private val currentConvoTracker: CurrentConvoTracker,
        private val unreadCountsHolder: UnreadCountsHolder,
        private val chatEventBus: ChatEventBus,
        @ApplicationScope private val scope: CoroutineScope,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        private val logBatchMutex = Mutex()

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
            val mlsFlow =
                combine(
                    mlsSdkManager.mlsEnabledFlow,
                    mlsSdkManager.observeConversationsForOwner(userDid),
                    mlsSdkManager.workspaceChannelIdsFlow,
                ) { mlsEnabled, list, workspaceChannelIds ->
                    if (!mlsEnabled) {
                        emptyList()
                    } else {
                        list
                            .filter { it.isActive && it.conversationID !in workspaceChannelIds }
                            .map { convo ->
                                val activeMembers = mlsSdkManager.getActiveMembersSnapshot(convo.conversationID)
                                val latestMsg = mlsSdkManager.peekMessagesSnapshot(convo.conversationID).lastOrNull()
                                val unreadCount =
                                    mlsSdkManager
                                        .peekMessagesSnapshot(convo.conversationID)
                                        .count { !it.isRead && !it.isSent }
                                UnifiedConversation.Mls(
                                    id = convo.conversationID,
                                    title = convo.title ?: "Conversation",
                                    lastMessagePreview = latestMsg?.previewText,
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
                }.flowOn(ioDispatcher)

            // Cache-first: Bluesky rows are served from Room so a cold start paints
            // last-known conversations immediately; refreshBluesky() reconciles in
            // the background.
            val blueskyFlow =
                blueskyConversationDao
                    .getConversations(userDid)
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
            val userDid =
                sessionManager.getSession()?.did
                    ?: return Result.failure(IllegalStateException("No session DID found"))

            return runCatching {
                val allConvos = mutableListOf<BlueskyConvo>()
                var cursor: String? = null
                var pagesLoaded = 0
                val maxPages = if (fullPagination) 10 else 1

                while (pagesLoaded < maxPages) {
                    val result =
                        blueskyRepo.listConversations(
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
            if (entries.isEmpty()) return
            val userDid = sessionManager.getSession()?.did ?: return
            scope.launch {
                logBatchMutex.withLock {
                    try {
                        val actionableIds = LinkedHashSet<String>()
                        for (entry in entries) {
                            when (entry) {
                                is ChatLogEntry.MessageCreated,
                                is ChatLogEntry.ConvoRead,
                                is ChatLogEntry.ConvoLeft,
                                is ChatLogEntry.ConvoMuteChanged,
                                is ChatLogEntry.ConvoAccepted,
                                is ChatLogEntry.ConvoBegan,
                                -> actionableIds.add(entry.convoId)
                                is ChatLogEntry.MessageDeleted,
                                is ChatLogEntry.ReactionChanged,
                                is ChatLogEntry.Ignored,
                                -> Unit
                            }
                        }
                        if (actionableIds.isEmpty()) return@withLock

                        // 1. Batch-prefetch all cached rows once (chunked to stay under SQLite parameter limit)
                        val cachedById = LinkedHashMap<String, BlueskyConversationEntity>()
                        actionableIds.toList().chunked(BlueskyConversationDao.SQLITE_IN_CHUNK_SIZE).forEach { chunk ->
                            blueskyConversationDao.getByConvoIds(userDid, chunk).forEach { row ->
                                cachedById[row.convoId] = row
                            }
                        }

                        // 2. Determine deduplicated set of conversations requiring a remote getConversation() RPC
                        val presentIds = cachedById.keys.toMutableSet()
                        val needsRemoteFetch = LinkedHashSet<String>()
                        for (entry in entries) {
                            when (entry) {
                                is ChatLogEntry.MessageCreated -> {
                                    if (entry.convoId !in presentIds) {
                                        needsRemoteFetch.add(entry.convoId)
                                    }
                                }
                                is ChatLogEntry.ConvoAccepted,
                                is ChatLogEntry.ConvoBegan,
                                -> {
                                    needsRemoteFetch.add(entry.convoId)
                                    presentIds.add(entry.convoId)
                                }
                                is ChatLogEntry.ConvoLeft -> {
                                    presentIds.remove(entry.convoId)
                                    needsRemoteFetch.remove(entry.convoId)
                                }
                                is ChatLogEntry.ConvoRead,
                                is ChatLogEntry.ConvoMuteChanged,
                                is ChatLogEntry.MessageDeleted,
                                is ChatLogEntry.ReactionChanged,
                                is ChatLogEntry.Ignored,
                                -> Unit
                            }
                        }

                        // 3. Fetch missing/newly accepted conversations concurrently OUTSIDE any Room transaction
                        val fetchedById: Map<String, BlueskyConvo> =
                            if (needsRemoteFetch.isEmpty()) {
                                emptyMap()
                            } else {
                                val semaphore = Semaphore(permits = MAX_CONCURRENT_CONVO_FETCHES)
                                coroutineScope {
                                    needsRemoteFetch
                                        .map { convoId ->
                                            async {
                                                semaphore.withPermit {
                                                    try {
                                                        blueskyRepo.getConversation(convoId).getOrNull()?.let { convo ->
                                                            convoId to convo
                                                        }
                                                    } catch (e: CancellationException) {
                                                        throw e
                                                    } catch (e: Exception) {
                                                        Timber.w(
                                                            e,
                                                            "UnifiedChatRepository: getConversation($convoId) threw during log batch",
                                                        )
                                                        null
                                                    }
                                                }
                                            }
                                        }.awaitAll()
                                        .filterNotNull()
                                        .toMap()
                                }
                            }

                        // 4. Fold all entries in exact arrival order in memory
                        val stateById = cachedById.toMutableMap()
                        val dirtyUpsertIds = LinkedHashSet<String>()
                        val dirtyDeleteIds = LinkedHashSet<String>()
                        val nowMs = System.currentTimeMillis()
                        val activeConvoId = currentConvoTracker.current.value

                        for (entry in entries) {
                            when (entry) {
                                is ChatLogEntry.MessageCreated -> {
                                    val existing = stateById[entry.convoId]
                                    val shouldIncrement = activeConvoId != entry.convoId
                                    if (existing != null) {
                                        stateById[entry.convoId] =
                                            existing.copy(
                                                lastMessagePreview = entry.message.text,
                                                lastActivityAt = entry.message.sentAt.time,
                                                unreadCount = if (shouldIncrement) existing.unreadCount + 1 else existing.unreadCount,
                                                updatedAt = nowMs,
                                            )
                                        dirtyUpsertIds.add(entry.convoId)
                                        dirtyDeleteIds.remove(entry.convoId)
                                    } else {
                                        val fetched = fetchedById[entry.convoId]
                                        if (fetched != null && fetched.status != "request") {
                                            stateById[entry.convoId] = fetched.toEntity(userDid)
                                            dirtyUpsertIds.add(entry.convoId)
                                            dirtyDeleteIds.remove(entry.convoId)
                                        }
                                    }
                                }

                                is ChatLogEntry.ConvoRead -> {
                                    val existing = stateById[entry.convoId]
                                    if (existing != null) {
                                        stateById[entry.convoId] = existing.copy(unreadCount = 0)
                                        dirtyUpsertIds.add(entry.convoId)
                                        dirtyDeleteIds.remove(entry.convoId)
                                    }
                                }

                                is ChatLogEntry.ConvoLeft -> {
                                    stateById.remove(entry.convoId)
                                    dirtyUpsertIds.remove(entry.convoId)
                                    dirtyDeleteIds.add(entry.convoId)
                                }

                                is ChatLogEntry.ConvoMuteChanged -> {
                                    val existing = stateById[entry.convoId]
                                    if (existing != null) {
                                        stateById[entry.convoId] = existing.copy(isMuted = entry.muted)
                                        dirtyUpsertIds.add(entry.convoId)
                                        dirtyDeleteIds.remove(entry.convoId)
                                    }
                                }

                                is ChatLogEntry.ConvoAccepted,
                                is ChatLogEntry.ConvoBegan,
                                -> {
                                    val fetched = fetchedById[entry.convoId]
                                    if (fetched != null && fetched.status != "request") {
                                        stateById[entry.convoId] = fetched.toEntity(userDid)
                                        dirtyUpsertIds.add(entry.convoId)
                                        dirtyDeleteIds.remove(entry.convoId)
                                    }
                                }

                                is ChatLogEntry.MessageDeleted,
                                is ChatLogEntry.ReactionChanged,
                                is ChatLogEntry.Ignored,
                                -> Unit
                            }
                        }

                        // 5. Commit all coalesced upserts and deletes in one atomic Room transaction
                        val upserts = dirtyUpsertIds.mapNotNull { stateById[it] }
                        val deletes = dirtyDeleteIds.toList()
                        if (upserts.isNotEmpty() || deletes.isNotEmpty()) {
                            blueskyConversationDao.applyLogBatch(userDid, upserts, deletes)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.e(e, "UnifiedChatRepository: failed to apply log batch to conversation cache")
                    }
                }
            }
        }

        suspend fun setConvoRead(convoId: String): Result<Unit> {
            val userDid =
                sessionManager.getSession()?.did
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
            val userDid =
                sessionManager.getSession()?.did
                    ?: return Result.failure(IllegalStateException("No session DID"))

            return runCatching {
                blueskyConversationDao.deleteByConvoId(userDid, convoId)
                blueskyRepo.leaveConversation(convoId)
                Unit
            }.onFailure {
                Timber.e(it, "UnifiedChatRepository: leaveBlueskyConvo failed for $convoId")
            }
        }

        suspend fun setBlueskyMuted(
            convoId: String,
            muted: Boolean,
        ): Result<Unit> {
            val userDid =
                sessionManager.getSession()?.did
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
            val convo =
                runCatching { BlueskyConvoCache.decode(convoJson) }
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
                otherMemberDid = convo.primaryPartner(ownerDid)?.did,
            )
        }

        companion object {
            internal const val MAX_CONCURRENT_CONVO_FETCHES = 4
        }
    }
