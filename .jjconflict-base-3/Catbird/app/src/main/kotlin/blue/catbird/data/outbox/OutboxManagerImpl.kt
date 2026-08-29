package blue.catbird.data.outbox

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.model.DraftPost
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.network.NetworkMonitor
import blue.catbird.services.interactions.PostInteractionService
import blue.catbird.services.posting.PostingService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.math.min

/**
 * Concrete implementation of [OutboxManager]. Handles durable storage of offline mutations,
 * automatic queue drainage on network restoration, exponential backoff, rate limiting, and
 * idempotency resolution.
 */
@Singleton
class OutboxManagerImpl @Inject constructor(
    private val outboxDao: OutboxDao,
    private val networkMonitor: NetworkMonitor,
    private val sessionManager: SessionManager,
    private val postingService: Provider<PostingService>,
    private val postInteractionService: Provider<PostInteractionService>,
    private val mlsMessageProcessor: Provider<MLSMessageProcessor>,
    private val blueskyRepository: Provider<BlueskyConversationRepository>,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : OutboxManager {

    companion object {
        const val MAX_RETRIES = 5
        const val BASE_BACKOFF_MS = 1_000L // 1 second
        const val MAX_BACKOFF_MS = 300_000L // 5 minutes
        const val RATE_LIMIT_DELAY_MS = 300L // 300ms throttling between requests to protect against HTTP 429
    }

    private val drainMutex = Mutex()

    init {
        // Observe network transitions: automatically drain pending actions when network is restored
        applicationScope.launch {
            networkMonitor.isOnline.collect { isOnline ->
                if (isOnline) {
                    Timber.d("Network connected: triggering auto-drain of outbox")
                    drainQueue()
                }
            }
        }
    }

    private fun resolveOwnerDid(explicitOwnerDid: String?): String {
        return explicitOwnerDid
            ?: sessionManager.getSession()?.did
            ?: "anonymous"
    }

    override suspend fun enqueuePost(draft: DraftPost, ownerDid: String?): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = PostOutboxPayload.fromDraftPost(draft)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "post_${effectiveOwner}_${draft.text.hashCode()}_${System.currentTimeMillis()}_${UUID.randomUUID()}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.CREATE_POST,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    override suspend fun enqueueLike(postUri: String, postCid: String, ownerDid: String?): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = InteractionOutboxPayload(postUri = postUri, postCid = postCid)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "like_${effectiveOwner}_${postUri}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.LIKE_POST,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    override suspend fun enqueueUnlike(likeUri: String, ownerDid: String?): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = InteractionOutboxPayload(postUri = "", recordUri = likeUri)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "unlike_${effectiveOwner}_${likeUri}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.UNLIKE_POST,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    override suspend fun enqueueRepost(postUri: String, postCid: String, ownerDid: String?): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = InteractionOutboxPayload(postUri = postUri, postCid = postCid)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "repost_${effectiveOwner}_${postUri}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.REPOST,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    override suspend fun enqueueUnrepost(repostUri: String, ownerDid: String?): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = InteractionOutboxPayload(postUri = "", recordUri = repostUri)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "unrepost_${effectiveOwner}_${repostUri}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.UNREPOST,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    override suspend fun enqueueMessage(
        conversationId: String,
        text: String,
        replyToId: String?,
        ownerDid: String?
    ): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = MessageOutboxPayload(conversationId = conversationId, text = text, replyToId = replyToId)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "msg_${effectiveOwner}_${conversationId}_${System.currentTimeMillis()}_${UUID.randomUUID()}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.SEND_MLS_MESSAGE,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    override suspend fun enqueueBskyMessage(
        conversationId: String,
        text: String,
        replyToId: String?,
        ownerDid: String?
    ): String = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        val actionId = UUID.randomUUID().toString()
        val payload = MessageOutboxPayload(conversationId = conversationId, text = text, replyToId = replyToId)
        val payloadJson = json.encodeToString(payload)
        val idempotencyKey = "bsky_msg_${effectiveOwner}_${conversationId}_${System.currentTimeMillis()}_${UUID.randomUUID()}"

        val entity = OutboxEntity(
            id = actionId,
            ownerDid = effectiveOwner,
            actionType = OutboxActionType.SEND_BSKY_DM,
            payloadJson = payloadJson,
            createdAt = System.currentTimeMillis(),
            scheduledAt = System.currentTimeMillis(),
            status = OutboxStatus.PENDING,
            retryCount = 0,
            idempotencyKey = idempotencyKey,
        )

        outboxDao.insertAction(entity)
        triggerDrainIfOnline(effectiveOwner)
        actionId
    }

    private fun triggerDrainIfOnline(ownerDid: String) {
        if (networkMonitor.isCurrentlyOnline()) {
            applicationScope.launch {
                drainQueue(ownerDid)
            }
        }
    }

    override suspend fun drainQueue(ownerDid: String?): OutboxDrainResult = withContext(ioDispatcher) {
        drainMutex.withLock {
            val effectiveOwner = resolveOwnerDid(ownerDid)
            var totalProcessed = 0
            var succeeded = 0
            var failedRetryable = 0
            var failedTerminal = 0

            val readyActions = outboxDao.getPendingActions(effectiveOwner, System.currentTimeMillis())
            if (readyActions.isEmpty()) {
                return@withLock OutboxDrainResult()
            }

            Timber.d("Starting outbox drain for $effectiveOwner (${readyActions.size} actions ready)")

            for (action in readyActions) {
                // If device lost connectivity mid-drain, abort gracefully
                if (!networkMonitor.isCurrentlyOnline()) {
                    Timber.d("Network disconnected mid-drain; pausing outbox replay")
                    break
                }

                totalProcessed++
                outboxDao.updateStatus(action.id, OutboxStatus.IN_FLIGHT, null, System.currentTimeMillis())

                try {
                    executeAction(action)
                    // Succeeded: remove from outbox
                    outboxDao.deleteAction(action.id)
                    succeeded++
                    Timber.d("Outbox action ${action.id} (${action.actionType}) completed successfully")
                } catch (e: Exception) {
                    Timber.w(e, "Outbox action ${action.id} (${action.actionType}) failed")

                    if (isIdempotencySuccess(action.actionType, e)) {
                        // Action was already applied or redundant on server -> treat as success
                        outboxDao.deleteAction(action.id)
                        succeeded++
                        Timber.i("Outbox action ${action.id} recognized as already completed on server (idempotent)")
                    } else if (isTerminalError(e) || action.retryCount + 1 >= MAX_RETRIES) {
                        outboxDao.updateStatus(
                            id = action.id,
                            status = OutboxStatus.FAILED_TERMINAL,
                            errorMessage = e.message ?: "Terminal failure",
                            lastAttemptAt = System.currentTimeMillis()
                        )
                        failedTerminal++
                    } else {
                        val nextRetry = action.retryCount + 1
                        val backoffMs = calculateExponentialBackoff(nextRetry)
                        val nextScheduledAt = System.currentTimeMillis() + backoffMs

                        outboxDao.updateRetry(
                            id = action.id,
                            status = OutboxStatus.FAILED_RETRYABLE,
                            retryCount = nextRetry,
                            scheduledAt = nextScheduledAt,
                            errorMessage = e.message ?: "Transient network failure",
                            lastAttemptAt = System.currentTimeMillis()
                        )
                        failedRetryable++
                    }
                }

                // Rate limiting delay between consecutive requests to prevent HTTP 429
                if (RATE_LIMIT_DELAY_MS > 0) {
                    delay(RATE_LIMIT_DELAY_MS)
                }
            }

            OutboxDrainResult(
                totalProcessed = totalProcessed,
                succeeded = succeeded,
                failedRetryable = failedRetryable,
                failedTerminal = failedTerminal
            )
        }
    }

    private suspend fun executeAction(action: OutboxEntity) {
        when (action.actionType) {
            OutboxActionType.CREATE_POST -> {
                val payload = json.decodeFromString<PostOutboxPayload>(action.payloadJson)
                val result = postingService.get().createPost(payload.toDraftPost())
                result.getOrThrow()
            }
            OutboxActionType.LIKE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                val result = postInteractionService.get().like(payload.postUri, payload.postCid)
                result.getOrThrow()
            }
            OutboxActionType.UNLIKE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                val uri = payload.recordUri ?: payload.postUri
                val result = postInteractionService.get().unlike(uri)
                result.getOrThrow()
            }
            OutboxActionType.REPOST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                val result = postInteractionService.get().repost(payload.postUri, payload.postCid)
                result.getOrThrow()
            }
            OutboxActionType.UNREPOST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                val uri = payload.recordUri ?: payload.postUri
                val result = postInteractionService.get().unrepost(uri)
                result.getOrThrow()
            }
            OutboxActionType.SEND_MLS_MESSAGE -> {
                val payload = json.decodeFromString<MessageOutboxPayload>(action.payloadJson)
                mlsMessageProcessor.get().sendMessage(payload.conversationId, payload.text)
            }
            OutboxActionType.DELETE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                val uri = payload.recordUri ?: payload.postUri
                val result = postInteractionService.get().deletePost(uri)
                result.getOrThrow()
            }
            OutboxActionType.SEND_BSKY_DM -> {
                val payload = json.decodeFromString<MessageOutboxPayload>(action.payloadJson)
                val result = blueskyRepository.get().sendMessage(
                    convoId = payload.conversationId,
                    text = payload.text,
                    replyToMessageId = payload.replyToId,
                )
                result.getOrThrow()
            }
        }
    }

    private fun isIdempotencySuccess(actionType: OutboxActionType, error: Throwable): Boolean {
        val msg = error.message?.lowercase() ?: ""
        return when (actionType) {
            OutboxActionType.LIKE_POST, OutboxActionType.REPOST -> {
                msg.contains("duplicaterecord") ||
                        msg.contains("already exists") ||
                        msg.contains("400") && msg.contains("duplicate")
            }
            OutboxActionType.UNLIKE_POST, OutboxActionType.UNREPOST, OutboxActionType.DELETE_POST -> {
                msg.contains("recordnotfound") ||
                        msg.contains("404") ||
                        msg.contains("not found")
            }
            else -> false
        }
    }

    private fun isTerminalError(error: Throwable): Boolean {
        val msg = error.message?.lowercase() ?: ""
        return msg.contains("invalid_token") ||
                msg.contains("expired_token") ||
                msg.contains("bad request") ||
                (msg.contains("400") && !msg.contains("duplicate")) ||
                msg.contains("invalidrequest")
    }

    private fun calculateExponentialBackoff(retryCount: Int): Long {
        val shift = min(retryCount, 8)
        val exponential = BASE_BACKOFF_MS * (1L shl shift)
        return min(MAX_BACKOFF_MS, exponential)
    }

    override fun observePendingCount(ownerDid: String?): Flow<Int> {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        return outboxDao.observePendingCount(effectiveOwner)
    }

    override fun observeOutbox(ownerDid: String?): Flow<List<OutboxEntity>> {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        return outboxDao.observeOutbox(effectiveOwner)
    }

    override suspend fun removeAction(id: String) = withContext(ioDispatcher) {
        outboxDao.deleteAction(id)
    }

    override suspend fun retryAction(id: String) = withContext(ioDispatcher) {
        val action = outboxDao.getActionById(id) ?: return@withContext
        outboxDao.updateRetry(
            id = id,
            status = OutboxStatus.PENDING,
            retryCount = action.retryCount,
            scheduledAt = System.currentTimeMillis(),
            errorMessage = null,
            lastAttemptAt = null
        )
        if (networkMonitor.isCurrentlyOnline()) {
            applicationScope.launch {
                drainQueue(action.ownerDid)
            }
        }
    }

    override suspend fun clearCompleted(ownerDid: String?) = withContext(ioDispatcher) {
        val effectiveOwner = resolveOwnerDid(ownerDid)
        outboxDao.deleteCompleted(effectiveOwner)
    }
}
