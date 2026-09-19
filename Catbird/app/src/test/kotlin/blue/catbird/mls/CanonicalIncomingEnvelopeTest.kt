package blue.catbird.mls

import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDirectRequestEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDirectRequestPublicationBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDirectRequestPublication
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedDirectRequestPublicationBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsApplicationEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsApplicationSendBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsCommitEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsCommitTransitionBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationCoordinates
import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsLeafRecoveryFulfillmentBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsLeafRecoveryFulfillmentEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsLeaveCommitFulfillmentBody
import blue.catbird.petrel.generated.BlueCatbirdChatDefsLeaveCommitFulfillmentEntry
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedApplicationSend
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedApplicationSendBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedCommitTransition
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedCommitTransitionBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeafRecoveryFulfillment
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeaveCommitFulfillment
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalIncomingEnvelopeTest {
    private enum class Route { APPLICATION, COMMIT, ADD, LEAVE }

    // Real generated entry/union wrappers exercise each production dispatch.
    // Bodies mock only transport fields: these fixtures are not MLS authentication proofs.
    private fun row(
        route: Route,
        outer: String = CID,
        prior: String = CID,
        next: String = CID,
        entryId: String = ID,
        seq: Int = 519,
        epoch: Int = 7,
        timestamp: String = STAMP,
        ciphertext: ByteArray = CIPHERTEXT,
        unexpectedBody: Boolean = false,
    ): BlueCatbirdChatDefsConversationEntry {
        val priorCoordinates = mockk<BlueCatbirdChatDefsConversationCoordinates> {
            every { conversationId } returns prior
            every { this@mockk.epoch } returns epoch
        }
        val nextCoordinates = mockk<BlueCatbirdChatDefsConversationCoordinates> {
            every { conversationId } returns next
            every { this@mockk.epoch } returns (if (epoch < 0) epoch else epoch + 1)
        }
        val actor = DID.parse("did:plc:abcdefghijklmnopqrstuvwx")
        val signature = Bytes(ByteArray(64))
        val unknown = JsonObject(emptyMap())
        return when (route) {
            Route.APPLICATION -> {
                val body = mockk<BlueCatbirdChatDefsApplicationSendBody> {
                    every { this@mockk.prior } returns priorCoordinates
                    every { actorDid } returns actor
                    every { applicationMessage.bytes } returns Bytes(ciphertext)
                }
                val union = if (unexpectedBody) BlueCatbirdChatDefsSignedApplicationSendBodyUnion.Unexpected(unknown)
                    else BlueCatbirdChatDefsSignedApplicationSendBodyUnion.ApplicationSendBody(body)
                BlueCatbirdChatDefsConversationEntry.ApplicationEntry(BlueCatbirdChatDefsApplicationEntry(
                    entryId, outer, seq, BlueCatbirdChatDefsSignedApplicationSend(union, signature), ATProtocolDate(timestamp),
                ))
            }
            Route.COMMIT -> {
                val body = mockk<BlueCatbirdChatDefsCommitTransitionBody> {
                    every { this@mockk.prior } returns priorCoordinates
                    every { this@mockk.next } returns nextCoordinates
                    every { actorDid } returns actor
                    every { commit.bytes } returns Bytes(ciphertext)
                }
                val union = if (unexpectedBody) BlueCatbirdChatDefsSignedCommitTransitionBodyUnion.Unexpected(unknown)
                    else BlueCatbirdChatDefsSignedCommitTransitionBodyUnion.CommitTransitionBody(body)
                BlueCatbirdChatDefsConversationEntry.CommitEntry(BlueCatbirdChatDefsCommitEntry(
                    entryId, outer, seq, BlueCatbirdChatDefsSignedCommitTransition(union, signature), ATProtocolDate(timestamp),
                ))
            }
            Route.ADD -> {
                val body = mockk<BlueCatbirdChatDefsLeafRecoveryFulfillmentBody> {
                    every { this@mockk.prior } returns priorCoordinates
                    every { this@mockk.next } returns nextCoordinates
                    every { actorDid } returns actor
                    every { commit.bytes } returns Bytes(ciphertext)
                }
                val union = if (unexpectedBody) BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion.Unexpected(unknown)
                    else BlueCatbirdChatDefsSignedLeafRecoveryFulfillmentBodyUnion.LeafRecoveryFulfillmentBody(body)
                BlueCatbirdChatDefsConversationEntry.LeafRecoveryFulfillmentEntry(BlueCatbirdChatDefsLeafRecoveryFulfillmentEntry(
                    entryId, outer, seq, BlueCatbirdChatDefsSignedLeafRecoveryFulfillment(union, signature), ATProtocolDate(timestamp),
                ))
            }
            Route.LEAVE -> {
                val body = mockk<BlueCatbirdChatDefsLeaveCommitFulfillmentBody> {
                    every { this@mockk.prior } returns priorCoordinates
                    every { this@mockk.next } returns nextCoordinates
                    every { actorDid } returns actor
                    every { commit.bytes } returns Bytes(ciphertext)
                }
                val union = if (unexpectedBody) BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion.Unexpected(unknown)
                    else BlueCatbirdChatDefsSignedLeaveCommitFulfillmentBodyUnion.LeaveCommitFulfillmentBody(body)
                BlueCatbirdChatDefsConversationEntry.LeaveCommitFulfillmentEntry(BlueCatbirdChatDefsLeaveCommitFulfillmentEntry(
                    entryId, outer, seq, BlueCatbirdChatDefsSignedLeaveCommitFulfillment(union, signature), ATProtocolDate(timestamp),
                ))
            }
        }
    }

    private fun rejected(route: Route, entry: BlueCatbirdChatDefsConversationEntry, requested: String = CID) {
        val error = runCatching { canonicalIncomingEnvelope(entry, requested) }.exceptionOrNull()
        assertTrue("$route expected typed InvalidInput, got $error", error is OrchestratorBridgeException.InvalidInput)
    }

    @Test
    fun `all four canonical routes preserve exact ciphertext id sequence epoch and timestamp`() {
        Route.entries.forEach { route ->
            val envelope = canonicalIncomingEnvelope(row(route), CID)!!
            assertEquals(CID, envelope.conversationId)
            assertEquals(ID, envelope.serverMessageId)
            assertEquals(519uL, envelope.serverSequence)
            assertEquals(if (route == Route.APPLICATION) 7uL else 8uL, envelope.serverEpoch)
            assertEquals(STAMP, envelope.timestamp)
            assertArrayEquals(CIPHERTEXT, envelope.ciphertext)
        }
    }

    @Test
    fun `all four routes reject requested outer and prior conversation substitution`() {
        Route.entries.forEach { route ->
            rejected(route, row(route), OTHER)
            rejected(route, row(route, outer = OTHER))
            rejected(route, row(route, prior = OTHER))
            rejected(route, row(route, outer = "legacy-cid", prior = "legacy-cid", next = "legacy-cid"), "legacy-cid")
            if (route != Route.APPLICATION) rejected(route, row(route, next = OTHER))
        }
    }

    @Test
    fun `known canonical routes reject malformed metadata reserved ids and unknown bodies`() {
        Route.entries.forEach { route ->
            for (id in listOf("membership-left:$ID:$ID", ID.uppercase(), "3958b8bb-5dc7-1982-a4e9-953998ad58ac")) {
                rejected(route, row(route, entryId = id))
            }
            for (seq in listOf(0, -1)) rejected(route, row(route, seq = seq))
            rejected(route, row(route, epoch = -1))
            for (stamp in listOf("2026-09-05T05:40:30Z", "2026-09-05T05:40:30.125+00:00", "2026-02-30T05:40:30.125Z", "2026-09-05T05:40:60.125Z")) {
                rejected(route, row(route, timestamp = stamp))
            }
            rejected(route, row(route, ciphertext = byteArrayOf()))
            rejected(route, row(route, unexpectedBody = true))
        }
        assertTrue(runCatching { canonicalIncomingEnvelope(
            BlueCatbirdChatDefsConversationEntry.Unexpected(JsonObject(emptyMap())), CID) }.isFailure)
    }

    @Test
    fun `request controls retain original evidence and never masquerade as application ciphertext`() {
        val body = mockk<BlueCatbirdChatDefsDirectRequestPublicationBody> {
            every { conversationId } returns CID
            every { next.conversationId } returns CID
            every { next.epoch } returns 7
            every { actorDid } returns DID.parse("did:plc:abcdefghijklmnopqrstuvwx")
        }
        val row = BlueCatbirdChatDefsConversationEntry.DirectRequestEntry(BlueCatbirdChatDefsDirectRequestEntry(
            ID, CID, 1, BlueCatbirdChatDefsSignedDirectRequestPublication(
                BlueCatbirdChatDefsSignedDirectRequestPublicationBodyUnion.DirectRequestPublicationBody(body),
                Bytes(ByteArray(64))), ATProtocolDate(STAMP)))
        // Mocked structural fields test only the host transport seam. Rust is
        // responsible for rejecting this deliberately non-proof raw record.
        val raw = """{"${'$'}type":"blue.catbird.chat.defs#directRequestEntry","opaque":"preserve exactly"}"""
        val envelope = canonicalIncomingEnvelope(row, CID, raw)!!
        assertEquals(raw, envelope.canonicalEntryJson)
        assertTrue(envelope.ciphertext.isEmpty())
        assertEquals(1uL, envelope.serverSequence)
        assertEquals(7uL, envelope.serverEpoch)
        assertTrue(runCatching { canonicalIncomingEnvelope(row, CID) }.exceptionOrNull() is OrchestratorBridgeException.InvalidInput)
        assertTrue(runCatching { canonicalIncomingEnvelope(row, OTHER, raw) }.exceptionOrNull() is OrchestratorBridgeException.InvalidInput)
    }

    private companion object {
        const val CID = "70f81686-7619-490d-8686-fd4e012183c4"
        const val OTHER = "f8488d44-7580-4101-8886-10e583edc2f1"
        const val ID = "3958b8bb-5dc7-4982-a4e9-953998ad58ac"
        const val STAMP = "2026-09-05T05:40:30.125Z"
        val CIPHERTEXT = byteArrayOf(0, 1, 2, 0xff.toByte())
    }
}
