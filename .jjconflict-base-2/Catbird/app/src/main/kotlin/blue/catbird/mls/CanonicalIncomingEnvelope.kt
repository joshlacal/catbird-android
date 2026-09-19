package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedApplicationSendBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedCommitTransitionBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder

private val CANONICAL_ENTRY_TIMESTAMP = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z$")
private val CANONICAL_ENTRY_TIME_FORMAT = DateTimeFormatterBuilder().appendInstant(3).toFormatter()

private fun invalidCanonicalEntry(field: String): Nothing =
    throw OrchestratorBridgeException.InvalidInput("Canonical conversation entry has invalid $field")

/** Transport coordinates remain bound before flattening an entry into the FFI envelope.
 * MLS decryption and sender verification still provide message authentication.
 */
internal fun canonicalIncomingEnvelope(
    entry: BlueCatbirdChatDefsConversationEntry,
    requestedConversationId: String,
): FfiIncomingEnvelope? {
    fun envelope(
        conversationId: String,
        entryId: String,
        seq: Int,
        receivedAt: String,
        priorConversationId: String,
        nextConversationId: String?,
        epoch: Int,
        actorDid: String,
        ciphertext: ByteArray,
    ): FfiIncomingEnvelope {
        if (!ConversationIdentity.isCanonicalStableID(conversationId) ||
            conversationId != requestedConversationId || priorConversationId != conversationId ||
            (nextConversationId != null && nextConversationId != conversationId)
        ) invalidCanonicalEntry("conversation binding")
        if (!ConversationIdentity.isCanonicalStableID(entryId)) invalidCanonicalEntry("entryId")
        if (seq <= 0) invalidCanonicalEntry("seq")
        if (epoch < 0) invalidCanonicalEntry("epoch")
        val timestamp = runCatching { Instant.parse(receivedAt) }.getOrNull()
        if (!CANONICAL_ENTRY_TIMESTAMP.matches(receivedAt) || timestamp == null ||
            CANONICAL_ENTRY_TIME_FORMAT.format(timestamp) != receivedAt
        ) invalidCanonicalEntry("receivedAt")
        if (actorDid.isEmpty()) invalidCanonicalEntry("actorDid")
        if (ciphertext.isEmpty()) invalidCanonicalEntry("MLS artifact bytes")
        return FfiIncomingEnvelope(
            conversationId = conversationId,
            senderDid = actorDid,
            ciphertext = ciphertext,
            timestamp = receivedAt,
            serverMessageId = entryId,
            serverSequence = seq.toULong(),
            serverEpoch = epoch.toULong(),
        )
    }
    return when (entry) {
        // This legacy envelope callback cannot return verified request-control
        // evidence. Keep its cursor stationary until shared dispatch consumes
        // the control; point-preview verification alone is not cursor authority.
        is BlueCatbirdChatDefsConversationEntry.DirectRequestEntry,
        is BlueCatbirdChatDefsConversationEntry.DirectRequestAcceptanceEntry ->
            invalidCanonicalEntry("request control requires shared verified dispatch")
        is BlueCatbirdChatDefsConversationEntry.ApplicationEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedApplicationSendBodyUnion.ApplicationSendBody)?.value
                ?: invalidCanonicalEntry("application body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.prior.conversationId, null, body.prior.epoch, body.actorDid.toString(), body.applicationMessage.bytes.data)
        }
        is BlueCatbirdChatDefsConversationEntry.CommitEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedCommitTransitionBodyUnion.CommitTransitionBody)?.value
                ?: invalidCanonicalEntry("commit body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.prior.conversationId, body.next.conversationId, body.next.epoch, body.actorDid.toString(), body.commit.bytes.data)
        }
        is BlueCatbirdChatDefsConversationEntry.LeafRecoveryFulfillmentEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion.LeafRecoveryFulfillmentBody)?.value
                ?: invalidCanonicalEntry("leaf fulfillment body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.prior.conversationId, body.next.conversationId, body.next.epoch, body.actorDid.toString(), body.commit.bytes.data)
        }
        is BlueCatbirdChatDefsConversationEntry.LeaveCommitFulfillmentEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion.LeaveCommitFulfillmentBody)?.value
                ?: invalidCanonicalEntry("leave fulfillment body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.prior.conversationId, body.next.conversationId, body.next.epoch, body.actorDid.toString(), body.commit.bytes.data)
        }
        else -> null
    }
}
