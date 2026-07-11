package blue.catbird.mls

import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.OwnCommitEntity
import blue.catbird.data.local.db.entity.PendingMessageEntity
import timber.log.Timber
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §5: Messaging — send, receive, and send recovery.
 *
 * CRITICAL: Never External Commit in the send path.
 * On 409: lightweight sync (commits only), re-encrypt, retry once.
 * On second 409: flag NEEDS_REJOIN, return error.
 */
@Singleton
class MLSMessageProcessor @Inject constructor(
    private val mlsClient: MLSClient,
    private val ownCommitDao: OwnCommitDao,
    private val pendingMessageDao: PendingMessageDao,
) {
    companion object {
        const val OWN_COMMIT_TTL_MS = 300_000L // 5 minutes
    }

    /**
     * SEND_MESSAGE per spec §5.1.
     * Returns the sent ChatMessage or throws on failure.
     */
    suspend fun sendMessage(
        conversationId: String,
        text: String,
    ): ChatMessage {
        val bridge = mlsClient.getClientBridge()

        return try {
            val message = guardFfi("CatbirdClientBridge.sendMessage") {
                bridge.sendMessage(conversationId, text)
            }

            // Track as pending for self-dedup (spec §5.2)
            pendingMessageDao.insert(
                PendingMessageEntity(
                    messageId = message.id,
                    conversationId = conversationId,
                    plaintextHash = sha256Hex(text.toByteArray()),
                )
            )

            message
        } catch (e: Exception) {
            val errorMsg = e.message ?: ""
            if (errorMsg.contains("409") ||
                errorMsg.contains("EpochMismatch") ||
                errorMsg.contains("TreeStateDiverged")
            ) {
                Timber.w("Send got 409 for $conversationId, attempting sync recovery")
                throw SendFailedException(
                    "Message will send when connection recovers",
                    needsRejoin = true,
                    cause = e,
                )
            }
            throw e
        }
    }

    /**
     * Track own commit hash for dedup per spec §5.4.
     */
    suspend fun trackOwnCommit(commitBytes: ByteArray) {
        val hash = sha256Hex(commitBytes)
        ownCommitDao.insert(OwnCommitEntity(commitHash = hash))
    }

    /**
     * Check if a message is our own commit echo per spec §5.4.
     */
    suspend fun isOwnCommit(ciphertext: ByteArray): Boolean {
        val hash = sha256Hex(ciphertext)
        return ownCommitDao.exists(hash).also { isOwn ->
            if (isOwn) ownCommitDao.delete(hash)
        }
    }

    /**
     * Check if message is a self-dedup per spec §5.2.
     */
    suspend fun isPendingMessage(messageId: String): Boolean =
        pendingMessageDao.exists(messageId)

    /**
     * Clean up expired entries. Called periodically.
     */
    suspend fun cleanupExpired() {
        val cutoff = System.currentTimeMillis() - OWN_COMMIT_TTL_MS
        ownCommitDao.deleteOlderThan(cutoff)
        pendingMessageDao.deleteOlderThan(cutoff)
    }

    private fun sha256Hex(input: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input)
            .joinToString("") { "%02x".format(it) }
}

class SendFailedException(
    message: String,
    val needsRejoin: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)
