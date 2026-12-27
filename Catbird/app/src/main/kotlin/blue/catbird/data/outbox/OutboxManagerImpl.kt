package blue.catbird.data.outbox

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.auth.sendAs
import blue.catbird.data.local.dao.OutboxDao
import blue.catbird.data.local.entities.OutboxActionType
import blue.catbird.data.local.entities.OutboxEntity
import blue.catbird.data.local.entities.OutboxStatus
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.di.IoDispatcher
import blue.catbird.domain.error.UiError
import blue.catbird.domain.error.UiErrorMapper
import blue.catbird.domain.model.DraftPost
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MlsSdkManager
import blue.catbird.network.NetworkMonitor
import blue.catbird.petrel.auth.gateway.GatewayException
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.services.feed.PostShadowManager
import blue.catbird.services.feed.ShadowUri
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
class OutboxManagerImpl
    @Inject
    constructor(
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
        private val postShadowManager: PostShadowManager = PostShadowManager(),
        private val retryScheduler: OutboxRetryScheduler = OutboxRetryScheduler.None,
        private val mediaStore: OutboxMediaStore? = null,
    ) : OutboxManager {
        /**
         * Field-injected so existing unit-test call sites using the primary constructor remain
         * source-compatible while production drains always run via [ATProtoClient.sendAs].
         */
        @Inject
        lateinit var atProtoClient: ATProtoClient

        private fun resolvedAtProtoClient(): ATProtoClient? = if (this::atProtoClient.isInitialized) atProtoClient else null

        companion object {
            const val MAX_RETRIES = 5
            const val BASE_BACKOFF_MS = 1_000L // 1 second
            const val MAX_BACKOFF_MS = 300_000L // 5 minutes
            const val RATE_LIMIT_DELAY_MS = 300L // 300ms throttling between requests to protect against HTTP 429
        }

        private val drainMutex = Mutex()

        /** Serializes "read the earliest waiting action, then schedule" (see [scheduleNextDrain]). */
        private val scheduleMutex = Mutex()

        init {
            // Re-arm the background drain for anything left from a previous process (waiting
            // retries, or rows stranded IN_FLIGHT by process death).
            applicationScope.launch {
                runCatching { scheduleNextDrain(resolveOwnerDid(null)) }
                    .onFailure { Timber.w(it, "Failed to schedule outbox drain at startup") }
            }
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

        override suspend fun enqueuePost(
            draft: DraftPost,
            ownerDid: String?,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                // Copy images out of cacheDir / content:// into filesDir so a queued post survives
                // cache eviction and process death.
                val durableDraft =
                    mediaStore?.let { store ->
                        val durableUris = store.persist(actionId, draft.images.map { it.uri })
                        draft.copy(images = draft.images.zip(durableUris) { image, uri -> image.copy(uri = uri) })
                    } ?: draft
                val payload =
                    PostOutboxPayload
                        .fromDraftPost(durableDraft)
                        .copy(
                            recordRkey =
                                blue.catbird.util.Tid
                                    .next(),
                        )
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "post_${effectiveOwner}_${draft.text.hashCode()}_${System.currentTimeMillis()}_${UUID.randomUUID()}"

                val entity =
                    OutboxEntity(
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

        override suspend fun enqueueLike(
            postUri: String,
            postCid: String,
            ownerDid: String?,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                val payload = InteractionOutboxPayload(postUri = postUri, postCid = postCid)
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "like_${effectiveOwner}_$postUri"

                val entity =
                    OutboxEntity(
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

        override suspend fun enqueueUnlike(
            likeUri: String,
            ownerDid: String?,
            postUri: String,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                val payload = InteractionOutboxPayload(postUri = postUri, recordUri = likeUri)
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "unlike_${effectiveOwner}_$likeUri"

                val entity =
                    OutboxEntity(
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

        override suspend fun enqueueRepost(
            postUri: String,
            postCid: String,
            ownerDid: String?,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                val payload = InteractionOutboxPayload(postUri = postUri, postCid = postCid)
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "repost_${effectiveOwner}_$postUri"

                val entity =
                    OutboxEntity(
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

        override suspend fun enqueueUnrepost(
            repostUri: String,
            ownerDid: String?,
            postUri: String,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                val payload = InteractionOutboxPayload(postUri = postUri, recordUri = repostUri)
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "unrepost_${effectiveOwner}_$repostUri"

                val entity =
                    OutboxEntity(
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
            ownerDid: String?,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                val payload = MessageOutboxPayload(conversationId = conversationId, text = text, replyToId = replyToId)
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "msg_${effectiveOwner}_${conversationId}_${System.currentTimeMillis()}_${UUID.randomUUID()}"

                val entity =
                    OutboxEntity(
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
            ownerDid: String?,
        ): String =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                val actionId = UUID.randomUUID().toString()
                val payload = MessageOutboxPayload(conversationId = conversationId, text = text, replyToId = replyToId)
                val payloadJson = json.encodeToString(payload)
                val idempotencyKey = "bsky_msg_${effectiveOwner}_${conversationId}_${System.currentTimeMillis()}_${UUID.randomUUID()}"

                val entity =
                    OutboxEntity(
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
            } else {
                // Offline: WorkManager runs the drain once connectivity returns, even if the app
                // has been backgrounded or killed by then. Scheduled through scheduleNextDrain so
                // a concurrent re-arm cannot replace this drain with a later one.
                applicationScope.launch {
                    runCatching { scheduleNextDrain(ownerDid, whenNothingWaitsMs = 0L) }
                        .onFailure {
                            Timber.w(it, "Failed to schedule offline outbox drain; scheduling immediately")
                            retryScheduler.scheduleDrain(0L)
                        }
                }
            }
        }

        /**
         * Schedules a drain for the earliest waiting action of [ownerDid]. Without this a
         * FAILED_RETRYABLE row only moved again on a network transition or a new enqueue.
         */
        private suspend fun scheduleNextDrain(
            ownerDid: String,
            whenNothingWaitsMs: Long? = null,
        ) {
            // The drain is unique work enqueued with REPLACE, so the last schedule wins. Reading
            // and scheduling under one lock means the last schedule always comes from the newest
            // read; otherwise a caller holding an older read could push a just-queued action
            // back to an older row's backoff time.
            scheduleMutex.withLock {
                val earliest = outboxDao.getEarliestScheduledAt(ownerDid)
                val delayMs =
                    if (earliest != null) {
                        (earliest - System.currentTimeMillis()).coerceAtLeast(0L)
                    } else {
                        whenNothingWaitsMs ?: return
                    }
                retryScheduler.scheduleDrain(delayMs)
            }
        }

        override suspend fun drainQueue(ownerDid: String?): OutboxDrainResult =
            withContext(ioDispatcher) {
                // Re-arm the background drain once this one ends. Launched (not awaited) so it runs
                // outside drainMutex and outside a calling OutboxDrainWorker, whose unique work the
                // REPLACE policy would otherwise cancel mid-run.
                val scheduleOwner = resolveOwnerDid(ownerDid)
                try {
                    drainLocked(ownerDid)
                } finally {
                    applicationScope.launch {
                        runCatching { scheduleNextDrain(scheduleOwner) }
                            .onFailure { Timber.w(it, "Failed to schedule next outbox drain") }
                    }
                }
            }

        private suspend fun drainLocked(ownerDid: String?): OutboxDrainResult =
            drainMutex.withLock {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                var totalProcessed = 0
                var succeeded = 0
                var failedRetryable = 0
                var failedTerminal = 0

                // Includes IN_FLIGHT rows: inside the mutex none is really in flight, so those were
                // stranded by a drain that died with its process and are sent again here.
                val readyActions = outboxDao.getDrainableActions(effectiveOwner, System.currentTimeMillis())
                if (readyActions.isEmpty()) {
                    return@withLock OutboxDrainResult()
                }

                Timber.d("Starting outbox drain for $effectiveOwner (${readyActions.size} actions ready)")

                var shouldContinue = true
                for (action in readyActions) {
                    if (!shouldContinue || !networkMonitor.isCurrentlyOnline()) {
                        Timber.d("Pausing outbox replay")
                        break
                    }
                    when (processAction(action)) {
                        SingleActionOutcome.SUCCEEDED -> {
                            totalProcessed++
                            succeeded++
                        }
                        SingleActionOutcome.FAILED_RETRYABLE -> {
                            totalProcessed++
                            failedRetryable++
                        }
                        SingleActionOutcome.FAILED_TERMINAL -> {
                            totalProcessed++
                            failedTerminal++
                        }
                        SingleActionOutcome.OWNER_UNAVAILABLE -> {
                            shouldContinue = false
                        }
                    }
                    if (shouldContinue && RATE_LIMIT_DELAY_MS > 0) {
                        delay(RATE_LIMIT_DELAY_MS)
                    }
                }

                OutboxDrainResult(
                    totalProcessed = totalProcessed,
                    succeeded = succeeded,
                    failedRetryable = failedRetryable,
                    failedTerminal = failedTerminal,
                )
            }

        private suspend fun processAction(action: OutboxEntity): SingleActionOutcome {
            outboxDao.updateStatus(action.id, OutboxStatus.IN_FLIGHT, null, System.currentTimeMillis())
            return try {
                val createdRecordUri = executeActionAsOwner(action)
                reconcileShadowOnSuccess(action, createdRecordUri)
                outboxDao.deleteAction(action.id)
                mediaStore?.delete(action.id)
                Timber.d("Outbox action ${action.id} (${action.actionType}) completed successfully")
                SingleActionOutcome.SUCCEEDED
            } catch (e: OwnerAccountUnavailableException) {
                revertActionForUnavailableOwner(action, e)
                SingleActionOutcome.OWNER_UNAVAILABLE
            } catch (e: Exception) {
                handleActionFailure(action, e)
            }
        }

        private suspend fun revertActionForUnavailableOwner(
            action: OutboxEntity,
            error: Throwable,
        ) {
            Timber.w(error, "Aborting outbox action ${action.id}; owner ${action.ownerDid} unavailable")
            outboxDao.updateStatus(
                id = action.id,
                status = OutboxStatus.PENDING,
                errorMessage = error.message,
                lastAttemptAt = action.lastAttemptAt,
            )
        }

        private suspend fun handleActionFailure(
            action: OutboxEntity,
            error: Exception,
        ): SingleActionOutcome =
            when {
                isOwnerUnavailableError(error) -> {
                    revertActionForUnavailableOwner(action, error)
                    SingleActionOutcome.OWNER_UNAVAILABLE
                }
                isIdempotencySuccess(action.actionType, error) -> {
                    reconcileShadowOnSuccess(action, null)
                    outboxDao.deleteAction(action.id)
                    mediaStore?.delete(action.id)
                    Timber.i("Outbox action ${action.id} recognized as already completed on server (idempotent)")
                    SingleActionOutcome.SUCCEEDED
                }
                isTerminalError(error) || action.retryCount + 1 >= MAX_RETRIES -> {
                    Timber.w(error, "Outbox action ${action.id} (${action.actionType}) failed terminally")
                    markTerminal(action, error)
                    SingleActionOutcome.FAILED_TERMINAL
                }
                else -> {
                    Timber.w(error, "Outbox action ${action.id} (${action.actionType}) failed; scheduling retry")
                    scheduleRetry(action, error)
                    SingleActionOutcome.FAILED_RETRYABLE
                }
            }

        private suspend fun markTerminal(
            action: OutboxEntity,
            e: Exception,
        ) {
            reconcileShadowOnTerminalFailure(action)
            val mapped =
                UiErrorMapper.map(
                    throwable = e,
                    fallbackTitle = "Couldn't send",
                    fallbackMessage = "This action couldn't be completed.",
                )
            outboxDao.updateStatus(
                id = action.id,
                status = OutboxStatus.FAILED_TERMINAL,
                errorMessage = mapped.message,
                lastAttemptAt = System.currentTimeMillis(),
            )
        }

        private suspend fun scheduleRetry(
            action: OutboxEntity,
            e: Exception,
        ) {
            val nextRetry = action.retryCount + 1
            val backoffMs = calculateExponentialBackoff(nextRetry)
            val nextScheduledAt = System.currentTimeMillis() + backoffMs
            val mapped =
                UiErrorMapper.map(
                    throwable = e,
                    fallbackTitle = "Couldn't send",
                    fallbackMessage = "We couldn't reach the server. We'll try again soon.",
                )

            outboxDao.updateRetry(
                id = action.id,
                status = OutboxStatus.FAILED_RETRYABLE,
                retryCount = nextRetry,
                scheduledAt = nextScheduledAt,
                errorMessage = mapped.message,
                lastAttemptAt = System.currentTimeMillis(),
            )
        }

        private suspend fun executeActionAsOwner(action: OutboxEntity): String? {
            val ownerDid = action.ownerDid.trim()
            if (ownerDid.isEmpty() || ownerDid == "anonymous") {
                throw OwnerAccountUnavailableException(action.ownerDid)
            }
            val client = resolvedAtProtoClient()
            val canUseSendAs = action.actionType != OutboxActionType.SEND_MLS_MESSAGE && client != null
            return if (canUseSendAs) {
                client!!.sendAs(ownerDid) { executeAction(action) }
            } else {
                if (!MlsSdkManager.canonicalDidEquals(sessionManager.getSession()?.did, ownerDid)) {
                    throw OwnerAccountUnavailableException(ownerDid)
                }
                executeAction(action)
            }
        }

        private suspend fun executeAction(action: OutboxEntity): String? {
            return when (action.actionType) {
                OutboxActionType.CREATE_POST -> {
                    val payload = json.decodeFromString<PostOutboxPayload>(action.payloadJson)
                    val service = postingService.get()
                    val draft =
                        payload.toDraftPost().let { d ->
                            val reply = d.replyTo
                            if (payload.needsReplyRootHealing && reply != null) {
                                d.copy(replyTo = service.healLegacyReplyRoot(reply))
                            } else {
                                d
                            }
                        }
                    val rkey = payload.recordRkey
                    // Idempotency: a previous attempt (lastAttemptAt set, including one stranded
                    // IN_FLIGHT by process death) may have created the record and lost the ack.
                    // The record key is fixed at enqueue time, so look before re-sending.
                    if (rkey != null && action.lastAttemptAt != null) {
                        service.findExistingPostUri(rkey)?.takeIf { it.isNotBlank() }?.let { existing ->
                            Timber.i("Outbox post ${action.id} already published at $existing; not re-sending")
                            return existing
                        }
                    }
                    val result = service.createPost(draft, rkey = rkey)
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
                    null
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
                    null
                }
                OutboxActionType.SEND_MLS_MESSAGE -> {
                    val payload = json.decodeFromString<MessageOutboxPayload>(action.payloadJson)
                    mlsMessageProcessor.get().sendMessage(payload.conversationId, payload.text)
                    null
                }
                OutboxActionType.DELETE_POST -> {
                    val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                    val uri = payload.recordUri ?: payload.postUri
                    val result = postInteractionService.get().deletePost(uri)
                    result.getOrThrow()
                    null
                }
                OutboxActionType.SEND_BSKY_DM -> {
                    val payload = json.decodeFromString<MessageOutboxPayload>(action.payloadJson)
                    val result =
                        blueskyRepository.get().sendMessage(
                            convoId = payload.conversationId,
                            text = payload.text,
                            replyToMessageId = payload.replyToId,
                        )
                    result.getOrThrow()
                    null
                }
            }
        }

        private fun reconcileShadowOnSuccess(
            action: OutboxEntity,
            createdRecordUri: String?,
        ) = reconcileOutboxShadowOnSuccess(json, postShadowManager, action, createdRecordUri)

        private fun reconcileShadowOnTerminalFailure(action: OutboxEntity) =
            reconcileOutboxShadowOnTerminalFailure(json, postShadowManager, action)

        private fun calculateExponentialBackoff(retryCount: Int): Long = calculateOutboxBackoff(retryCount, BASE_BACKOFF_MS, MAX_BACKOFF_MS)

        override fun observePendingCount(ownerDid: String?): Flow<Int> {
            val effectiveOwner = resolveOwnerDid(ownerDid)
            return outboxDao.observePendingCount(effectiveOwner)
        }

        override fun observeOutbox(ownerDid: String?): Flow<List<OutboxEntity>> {
            val effectiveOwner = resolveOwnerDid(ownerDid)
            return outboxDao.observeOutbox(effectiveOwner)
        }

        override suspend fun getActionById(id: String): OutboxEntity? =
            withContext(ioDispatcher) {
                outboxDao.getActionById(id)
            }

        override suspend fun removeAction(id: String): Unit =
            withContext(ioDispatcher) {
                outboxDao.deleteAction(id)
                mediaStore?.delete(id)
            }

        override suspend fun retryAction(id: String) =
            withContext(ioDispatcher) {
                val action = outboxDao.getActionById(id) ?: return@withContext
                val resetRetryCount = if (action.status == OutboxStatus.FAILED_TERMINAL) 0 else action.retryCount
                outboxDao.updateRetry(
                    id = id,
                    status = OutboxStatus.PENDING,
                    retryCount = resetRetryCount,
                    scheduledAt = System.currentTimeMillis(),
                    errorMessage = null,
                    lastAttemptAt = action.lastAttemptAt,
                )
                if (networkMonitor.isCurrentlyOnline()) {
                    applicationScope.launch {
                        drainQueue(action.ownerDid)
                    }
                }
            }

        override suspend fun clearCompleted(ownerDid: String?) =
            withContext(ioDispatcher) {
                val effectiveOwner = resolveOwnerDid(ownerDid)
                outboxDao.deleteCompleted(effectiveOwner)
            }
    }

private enum class SingleActionOutcome {
    SUCCEEDED,
    FAILED_RETRYABLE,
    FAILED_TERMINAL,
    OWNER_UNAVAILABLE,
}

private class OwnerAccountUnavailableException(
    ownerDid: String,
) : IllegalStateException("Account $ownerDid is no longer signed in or available; aborting outbox item")

private fun isOwnerUnavailableError(error: Throwable): Boolean =
    error is OwnerAccountUnavailableException ||
        error is GatewayException.MissingSession ||
        (error is IllegalStateException && error.message?.startsWith("No session to send as ") == true)

private fun reconcileOutboxShadowOnSuccess(
    json: Json,
    postShadowManager: PostShadowManager,
    action: OutboxEntity,
    createdRecordUri: String?,
) {
    runCatching {
        when (action.actionType) {
            OutboxActionType.LIKE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank() && !createdRecordUri.isNullOrBlank()) {
                    postShadowManager.update(payload.postUri) { it.copy(likeUri = ShadowUri.Set(createdRecordUri)) }
                }
            }
            OutboxActionType.UNLIKE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank()) {
                    postShadowManager.update(payload.postUri) { it.copy(likeUri = ShadowUri.Cleared) }
                }
            }
            OutboxActionType.REPOST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank() && !createdRecordUri.isNullOrBlank()) {
                    postShadowManager.update(payload.postUri) { it.copy(repostUri = ShadowUri.Set(createdRecordUri)) }
                }
            }
            OutboxActionType.UNREPOST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank()) {
                    postShadowManager.update(payload.postUri) { it.copy(repostUri = ShadowUri.Cleared) }
                }
            }
            else -> {}
        }
    }.onFailure { Timber.w(it, "Failed to reconcile shadow on success for ${action.id}") }
}

private fun reconcileOutboxShadowOnTerminalFailure(
    json: Json,
    postShadowManager: PostShadowManager,
    action: OutboxEntity,
) {
    runCatching {
        when (action.actionType) {
            OutboxActionType.LIKE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank()) {
                    postShadowManager.update(payload.postUri) { it.copy(likeUri = null) }
                }
            }
            OutboxActionType.UNLIKE_POST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank()) {
                    postShadowManager.update(payload.postUri) {
                        it.copy(likeUri = payload.recordUri?.let { uri -> ShadowUri.Set(uri) })
                    }
                }
            }
            OutboxActionType.REPOST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank()) {
                    postShadowManager.update(payload.postUri) { it.copy(repostUri = null) }
                }
            }
            OutboxActionType.UNREPOST -> {
                val payload = json.decodeFromString<InteractionOutboxPayload>(action.payloadJson)
                if (payload.postUri.isNotBlank()) {
                    postShadowManager.update(payload.postUri) {
                        it.copy(repostUri = payload.recordUri?.let { uri -> ShadowUri.Set(uri) })
                    }
                }
            }
            else -> {}
        }
    }.onFailure { Timber.w(it, "Failed to reconcile shadow on terminal failure for ${action.id}") }
}

private fun isIdempotencySuccess(
    actionType: OutboxActionType,
    error: Throwable,
): Boolean {
    val msg = error.message?.lowercase() ?: ""
    return when (actionType) {
        OutboxActionType.LIKE_POST, OutboxActionType.REPOST -> {
            msg.contains("duplicaterecord") ||
                msg.contains("already exists") ||
                msg.contains("400") &&
                msg.contains("duplicate")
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
    if (UiErrorMapper.map(error).kind == UiError.Kind.AUTH) {
        return true
    }
    val msg = error.message?.lowercase() ?: ""
    return msg.contains("invalid_token") ||
        msg.contains("expired_token") ||
        msg.contains("bad request") ||
        (msg.contains("400") && !msg.contains("duplicate")) ||
        msg.contains("invalidrequest")
}

private fun calculateOutboxBackoff(
    retryCount: Int,
    baseMs: Long,
    maxMs: Long,
): Long {
    val shift = min(retryCount, 8)
    val exponential = baseMs * (1L shl shift)
    return min(maxMs, exponential)
}
