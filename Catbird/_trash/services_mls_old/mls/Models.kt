package blue.catbird.services.mls

import kotlinx.serialization.Serializable
import java.util.UUID
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.text.SimpleDateFormat

/**
 * Key package item for registration/upload.
 */
@Serializable
data class KeyPackageItem(
    val keyPackage: String, // Base64-encoded
    val cipherSuite: String,
    val expires: String // ISO 8601 date
)

/**
 * Key package statistics from server.
 */
data class KeyPackageStats(
    val available: Int,
    val total: Int,
    val threshold: Int
)

/**
 * Device registration response.
 */
data class RegisterDeviceResponse(
    val deviceId: String?,
    val mlsDid: String?,
    val autoJoinedConvos: List<String>?,
    val welcomeMessages: List<ByteArray>?
)

/**
 * Device deletion response.
 */
data class DeleteDeviceResponse(
    val deleted: Boolean,
    val keyPackagesDeleted: Int?
)

/**
 * Key package hash entry
 */
data class KeyPackageHashEntry(
    val did: String,
    val hash: String
)

// API Result types
data class KeyPackagesResult(val keyPackages: List<KeyPackageData>)
data class KeyPackageData(val did: String, val keyPackageData: ByteArray, val hash: String)
data class APICreateConversationResult(val success: Boolean, val conversation: ConvoView)
data class APIAddMembersResult(val success: Boolean, val newEpoch: Int)
data class APILeaveResult(val success: Boolean)

data class SendMessageResult(
    val messageId: String,
    val receivedAt: String, // ISO 8601 string
    val seq: Int,
    val epoch: Int
)

data class ListConversationsResult(val conversations: List<ConvoView>)

@Serializable
data class MLSKeyPackageUploadData(
    val keyPackage: String,
    val cipherSuite: String,
    val expires: String? = null,
    val idempotencyKey: String? = null
)

data class MLSGroupState(
    val groupId: String,
    val convoId: String,
    val epoch: ULong,
    val members: Set<String>
)

sealed class ConversationInitState {
    object Initializing : ConversationInitState()
    object Active : ConversationInitState()
    data class Failed(val reason: String) : ConversationInitState()
}

data class PendingMessage(
    val messageID: String,
    val conversationID: String,
    val plaintext: String,
    val embed: MLSEmbedData?,
    val senderDID: String,
    val timestamp: Long,
    val epoch: Long,
    val seq: Long
)

data class SyncKeyPackagesResult(
    val orphanedCount: Int,
    val deletedCount: Int,
    val remainingAvailable: Int
)

interface MLSStateObserver {
    val id: UUID
    fun onStateChange(event: MLSStateEvent)
}

sealed class MLSStateEvent {
    data class ConversationCreated(val convo: ConvoView) : MLSStateEvent()
    data class MembersAdded(val convoId: String, val memberDids: List<String>) : MLSStateEvent()
    data class EpochUpdated(val convoId: String, val epoch: Int) : MLSStateEvent()
    data class ConversationLeft(val convoId: String) : MLSStateEvent()
    data class MessageSent(val messageId: String, val timestamp: Long) : MLSStateEvent()
    data class SyncCompleted(val count: Int) : MLSStateEvent()
    data class SyncFailed(val cause: Throwable) : MLSStateEvent()
}

data class UploadKeyPackagesBatchResult(
    val succeeded: Int,
    val failed: Int
)

data class UploadKeyPackagesResult(val success: Boolean)

// Domain Models
data class ConvoView(
    val convoId: String,
    val groupId: String,
    val title: String,
    val description: String?,
    val epoch: Long,
    val members: List<MemberView>,
    val confirmationTag: String? = null
)

data class MemberView(
    val did: String,
    val isAdmin: Boolean
)

data class DecryptedMessage(
    val messageId: String,
    val plaintext: String,
    val senderDID: String,
    val timestamp: Long,
    val epoch: Long,
    val sequenceNumber: Long
)

data class MessageMetadata(
    val messageId: String,
    val timestamp: Long,
    val sequenceNumber: Long,
    val epoch: Long
)

data class MLSEmbedData(
    val type: String,
    val url: String? = null,
    val title: String? = null,
    val description: String? = null,
    val image: ByteArray? = null,
    val imageEmbed: MLSImageEmbed? = null,
    val postEmbed: PostEmbed? = null
)

/**
 * Bluesky post embed for sharing posts in MLS chat.
 */
@Serializable
data class PostEmbed(
    val uri: String,
    val cid: String,
    val authorDid: String,
    val authorHandle: String,
    val authorDisplayName: String? = null,
    val authorAvatarUrl: String? = null,
    val text: String,
    val createdAt: String,
    val likeCount: Int = 0,
    val replyCount: Int = 0,
    val repostCount: Int = 0,
    val images: List<PostEmbedImage> = emptyList()
)

@Serializable
data class PostEmbedImage(
    val thumb: String,
    val alt: String = ""
)

/**
 * Image embed metadata for E2E encrypted image attachments.
 * Mirrors the iOS MLSImageEmbed structure from CatbirdMLSCore.
 *
 * The image is encrypted client-side before upload. The key, iv, and sha256
 * are included in the MLS message payload so recipients can decrypt.
 */
@kotlinx.serialization.Serializable
data class MLSImageEmbed(
    val blobId: String,
    val key: String,       // Base64-encoded AES key
    val iv: String,        // Base64-encoded IV
    val sha256: String,    // Hex-encoded SHA-256 of plaintext
    val contentType: String,
    val size: Int,
    val width: Int,
    val height: Int,
    val altText: String? = null,
    val blurhash: String? = null
)

/**
 * Result from blob upload API.
 */
data class BlobUploadResult(
    val blobId: String,
    val size: Int
)

data class MessageEvent(
    val messageId: String,
    val ciphertext: ByteArray,
    val senderDID: String,
    val timestamp: Long,
    val epoch: Long,
    val sequenceNumber: Long
)

data class CommitEvent(
    val commitData: ByteArray,
    val senderDID: String,
    val timestamp: Long,
    val epoch: Long
)


/**
 * Delivery status for optimistic messages.
 */
enum class DeliveryStatus {
    SENDING,
    SENT,
    DELIVERED,
    FAILED
}

/**
 * Optimistic message shown immediately before server confirmation.
 * Mirrors iOS OptimisticMessage struct.
 */
data class OptimisticMessage(
    val localId: String = java.util.UUID.randomUUID().toString(),
    val text: String,
    val imageEmbed: MLSImageEmbed? = null,
    val senderDid: String,
    val timestamp: Date = Date(),
    val status: DeliveryStatus = DeliveryStatus.SENDING,
    val errorMessage: String? = null
)

/**
 * Aggregated reaction count for display in the UI.
 * Groups reactions by emoji with count and reactor info.
 */
data class ReactionSummary(
    val emoji: String,
    val count: Int,
    val reactors: List<String>, // DIDs
    val didCurrentUserReact: Boolean
)

/**
 * Cache of SHA-256 hashes of outgoing commits (spec §5.4).
 * Used to detect our own commits echoed back via sync.
 * Entries expire after 5 minutes.
 */
class OwnCommitCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun track(commitBytes: ByteArray) {
        cleanup()
        val hash = sha256Hex(commitBytes)
        cache[hash] = System.currentTimeMillis()
    }

    fun isOwnCommit(ciphertextBytes: ByteArray): Boolean {
        cleanup()
        val hash = sha256Hex(ciphertextBytes)
        return cache.remove(hash) != null
    }

    private fun cleanup() {
        val cutoff = System.currentTimeMillis() - TTL_MS
        cache.entries.removeAll { it.value < cutoff }
    }

    private fun sha256Hex(data: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest(data).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TTL_MS = 300_000L // 5 minutes
    }
}

/**
 * Helper extension for Date to ISO 8601 string conversion
 */
fun Date.toISOString(): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    sdf.timeZone = TimeZone.getTimeZone("UTC")
    return sdf.format(this)
}
