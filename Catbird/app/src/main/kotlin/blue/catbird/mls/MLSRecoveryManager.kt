package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import kotlinx.coroutines.delay
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §8: Recovery State Machine.
 *
 * States: HEALTHY, NEEDS_REJOIN, UNRECOVERABLE_LOCAL, RESET_PENDING
 * (persisted to Room via ConversationEntity flags)
 *
 * External Commits ONLY happen here (deferred recovery) or in missing-group
 * inline recovery. NEVER in send path.
 */
@Singleton
class MLSRecoveryManager @Inject constructor(
    private val mlsClient: MLSClient,
    private val conversationDao: ConversationDao,
    private val sessionManager: SessionManager,
) {
    companion object {
        const val MAX_REJOIN_ATTEMPTS = 3
        const val MIN_REJOIN_INTERVAL_MS = 30_000L // Global, across ALL conversations
        val REJOIN_BACKOFF_MS = longArrayOf(30_000, 120_000, 600_000) // 30s, 2m, 10m
        const val DEFERRED_PAUSE_MS = 200L // Between conversations
    }

    private var lastRejoinAttemptTime = 0L

    /**
     * DEFERRED_RECOVERY per spec §8.5.
     * Called after each sync cycle by MLSSyncEngine.
     */
    suspend fun runDeferredRecovery() {
        if (!mlsClient.isInitialized) return
        val userDid = sessionManager.getSession()?.did ?: return
        val bridge = mlsClient.getClientBridge()

        // Phase 1: Server-initiated resets (highest priority)
        val resetPending = conversationDao.getResetPendingConversations(userDid)
        for (conversation in resetPending) {
            if (!canAttemptRejoin()) {
                Timber.d("Global rejoin cooldown active, deferring reset recovery")
                break
            }
            try {
                Timber.i("Processing reset for ${conversation.conversationID}")
                bridge.rejoinConversation(conversation.conversationID)
                // Clear resetPending AND pin the generation we just processed
                // so the next reconciler tick doesn't re-flag against the same
                // reset. lastKnownResetGeneration was persisted by the
                // reconciler when RESET_PENDING was raised.
                conversationDao.clearResetPendingAt(
                    conversationID = conversation.conversationID,
                    generation = conversation.lastKnownResetGeneration,
                )
                conversationDao.markNeedsRejoin(conversation.conversationID, false)
                conversationDao.setRejoinAttempts(conversation.conversationID, 0)
                lastRejoinAttemptTime = System.currentTimeMillis()
            } catch (e: Exception) {
                Timber.e(e, "Reset recovery failed for ${conversation.conversationID}")
            }
            delay(DEFERRED_PAUSE_MS)
        }

        // Phase 2: Client-detected recovery
        val needsRejoin = conversationDao.getNeedsRejoinConversations(userDid)
        for (conversation in needsRejoin) {
            if (!canAttemptRejoin()) break
            if (conversation.rejoinAttempts >= MAX_REJOIN_ATTEMPTS) {
                conversationDao.setUnrecoverableLocal(conversation.conversationID, true)
                conversationDao.markNeedsRejoin(conversation.conversationID, false)
                Timber.w("${conversation.conversationID} is unrecoverable after $MAX_REJOIN_ATTEMPTS attempts")
                continue
            }

            // Check per-conversation backoff
            val backoffMs = REJOIN_BACKOFF_MS.getOrElse(conversation.rejoinAttempts) {
                REJOIN_BACKOFF_MS.last()
            }
            val rejoinRequestedAt = conversation.rejoinRequestedAt?.time ?: 0L
            if (System.currentTimeMillis() - rejoinRequestedAt < backoffMs) continue

            try {
                Timber.i("Attempting rejoin for ${conversation.conversationID} (attempt ${conversation.rejoinAttempts + 1})")
                bridge.rejoinConversation(conversation.conversationID)
                conversationDao.markNeedsRejoin(conversation.conversationID, false)
                conversationDao.setRejoinAttempts(conversation.conversationID, 0)
                lastRejoinAttemptTime = System.currentTimeMillis()
            } catch (e: Exception) {
                conversationDao.setRejoinAttempts(
                    conversation.conversationID,
                    conversation.rejoinAttempts + 1,
                )
                lastRejoinAttemptTime = System.currentTimeMillis()
                Timber.e(e, "Rejoin failed for ${conversation.conversationID}")
            }
            delay(DEFERRED_PAUSE_MS)
        }
    }

    /**
     * Global rejoin interval check per spec §8.4.
     * 30-second minimum between ANY External Commit across all conversations.
     */
    private fun canAttemptRejoin(): Boolean =
        System.currentTimeMillis() - lastRejoinAttemptTime >= MIN_REJOIN_INTERVAL_MS
}
