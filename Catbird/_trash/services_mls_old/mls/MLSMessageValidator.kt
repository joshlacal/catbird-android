package blue.catbird.services.mls

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed class ValidationResult {
    object Valid : ValidationResult()
    data class InvalidEpoch(val messageEpoch: Long, val currentEpoch: Long, val reason: String) : ValidationResult()
    data class UnknownSender(val senderDID: String, val groupId: String) : ValidationResult()
    data class DuplicateMessage(val messageId: String) : ValidationResult()
    data class InvalidState(val reason: String) : ValidationResult()
}

@Singleton
class MLSMessageValidator @Inject constructor(
    private val recoveryManager: MLSRecoveryManager
) {
    companion object {
        private const val TAG = "MLSMessageValidator"
        private const val MAX_FORWARD_EPOCH_DISTANCE = 5
        private const val MAX_PAST_EPOCHS = 10
        private const val DEDUP_WINDOW_SIZE = 1000
    }

    // Per-conversation deduplication sets keyed by convoId
    private val seenMessages = ConcurrentHashMap<String, LinkedHashSet<String>>()

    // Per-conversation last-seen sequence numbers keyed by convoId
    private val lastSeenSeq = ConcurrentHashMap<String, Long>()

    fun validateIncoming(
        message: MessageEvent,
        groupId: String,
        currentEpoch: Long,
        knownMembers: Set<String>
    ): ValidationResult {
        // Check duplicate by messageId
        val seen = seenMessages.getOrPut(message.messageId.substringBefore(':').ifEmpty { groupId }) {
            LinkedHashSet()
        }
        val convoSeen = seenMessages.getOrPut(groupId) { LinkedHashSet() }
        if (convoSeen.contains(message.messageId)) {
            Log.w(TAG, "Duplicate message rejected: ${message.messageId} in group ${groupId.take(16)}")
            return ValidationResult.DuplicateMessage(message.messageId)
        }

        // Epoch range validation
        val epochDelta = message.epoch - currentEpoch
        if (epochDelta > MAX_FORWARD_EPOCH_DISTANCE) {
            Log.w(TAG, "Message epoch too far ahead: message=${message.epoch}, current=$currentEpoch, delta=$epochDelta")
            return ValidationResult.InvalidEpoch(
                message.epoch, currentEpoch,
                "Epoch ${message.epoch} is $epochDelta ahead of current $currentEpoch (max forward: $MAX_FORWARD_EPOCH_DISTANCE)"
            )
        }
        if (epochDelta < -MAX_PAST_EPOCHS) {
            Log.w(TAG, "Message epoch too far behind: message=${message.epoch}, current=$currentEpoch")
            return ValidationResult.InvalidEpoch(
                message.epoch, currentEpoch,
                "Epoch ${message.epoch} is ${-epochDelta} behind current $currentEpoch (max past: $MAX_PAST_EPOCHS)"
            )
        }

        // Sender membership validation
        if (knownMembers.isNotEmpty() && message.senderDID !in knownMembers) {
            Log.w(TAG, "Unknown sender ${message.senderDID.take(30)} in group ${groupId.take(16)}")
            return ValidationResult.UnknownSender(message.senderDID, groupId)
        }

        // Track message for dedup (evict oldest if window exceeded)
        convoSeen.add(message.messageId)
        if (convoSeen.size > DEDUP_WINDOW_SIZE) {
            val iter = convoSeen.iterator()
            iter.next()
            iter.remove()
        }

        // Track sequence number
        lastSeenSeq[groupId] = maxOf(lastSeenSeq[groupId] ?: 0L, message.sequenceNumber)

        return ValidationResult.Valid
    }

    fun validateOutgoing(
        plaintext: String,
        groupId: String,
        conversations: Map<String, ConvoView>
    ): ValidationResult {
        // Verify the group/conversation exists
        val convo = conversations.values.find { it.groupId == groupId }
        if (convo == null) {
            Log.w(TAG, "Cannot send to unknown group: ${groupId.take(16)}")
            return ValidationResult.InvalidState("Group $groupId not found in active conversations")
        }

        // Verify plaintext is not empty
        if (plaintext.isBlank()) {
            Log.w(TAG, "Cannot send empty message to group ${groupId.take(16)}")
            return ValidationResult.InvalidState("Message plaintext must not be empty")
        }

        // Verify group is not currently recovering
        if (recoveryManager.isRecovering(convo.convoId)) {
            Log.w(TAG, "Cannot send to group ${groupId.take(16)}: auto-recovery in progress")
            return ValidationResult.InvalidState("Conversation recovery in progress")
        }

        return ValidationResult.Valid
    }

    fun getLastSeenSequence(groupId: String): Long? = lastSeenSeq[groupId]

    fun clearConversation(groupId: String) {
        seenMessages.remove(groupId)
        lastSeenSeq.remove(groupId)
    }
}
