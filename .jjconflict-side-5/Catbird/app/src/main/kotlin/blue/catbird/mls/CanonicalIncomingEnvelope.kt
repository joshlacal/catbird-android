package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedApplicationSendBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedCommitTransitionBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDirectRequestPublicationBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDirectRequestAcceptanceBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedConversationCloseBodyUnion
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
    originalEntryJson: String? = null,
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
        canonicalEntryJson: String? = null,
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
        if (ciphertext.isEmpty() && canonicalEntryJson == null) invalidCanonicalEntry("MLS artifact bytes")
        return FfiIncomingEnvelope(
            conversationId = conversationId,
            senderDid = actorDid,
            ciphertext = ciphertext,
            timestamp = receivedAt,
            serverMessageId = entryId,
            serverSequence = seq.toULong(),
            serverEpoch = epoch.toULong(),
            canonicalEntryJson = canonicalEntryJson,
        )
    }
    return when (entry) {
        // Preserve the original signed control, including all wire discriminators.
        // Rust verifies its proof and durable projection before advancing the cursor.
        is BlueCatbirdChatDefsConversationEntry.DirectRequestEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedDirectRequestPublicationBodyUnion.DirectRequestPublicationBody)?.value
                ?: invalidCanonicalEntry("request publication body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.conversationId, body.next.conversationId, body.next.epoch, body.actorDid.toString(), byteArrayOf(),
                originalEntryJson ?: invalidCanonicalEntry("original request control"))
        }
        is BlueCatbirdChatDefsConversationEntry.DirectRequestAcceptanceEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedDirectRequestAcceptanceBodyUnion.DirectRequestAcceptanceBody)?.value
                ?: invalidCanonicalEntry("request acceptance body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.prior.conversationId, body.next.conversationId, body.next.epoch, body.actorDid.toString(), byteArrayOf(),
                originalEntryJson ?: invalidCanonicalEntry("original acceptance control"))
        }
        is BlueCatbirdChatDefsConversationEntry.ConversationCloseEntry -> {
            val row = entry.value
            val body = (row.signedRequest.body as? BlueCatbirdChatDefsSignedConversationCloseBodyUnion.ConversationCloseBody)?.value
                ?: invalidCanonicalEntry("conversation close body")
            envelope(row.conversationId, row.entryId, row.seq, row.receivedAt.toString(),
                body.prior.conversationId, null, body.prior.epoch, body.actorDid.toString(), byteArrayOf(),
                originalEntryJson ?: invalidCanonicalEntry("original close control"))
        }
        is BlueCatbirdChatDefsConversationEntry.Unexpected -> invalidCanonicalEntry("unsupported entry kind")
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
