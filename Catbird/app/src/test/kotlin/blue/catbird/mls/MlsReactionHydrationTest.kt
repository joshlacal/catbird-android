package blue.catbird.mls

import blue.catbird.data.local.db.entity.ReactionEntity
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class MlsReactionHydrationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun testWrappingKey(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return generator.generateKey()
    }

    private fun testManager(): MlsSdkManager =
        MlsSdkManager.forTesting(
            tempFolder.newFolder(),
            tempFolder.newFolder(),
            AndroidKeyStoreBridge.inMemoryForTesting(testWrappingKey()),
            AndroidPlatformTransport(OkHttpClient(), authHeaderProvider = { null }),
            { true },
        )

    private fun reactionRow(
        id: String,
        targetMessageId: String,
        emoji: String,
        senderDid: String,
        seq: Long,
        createdAtMs: Long,
        action: String? = "add",
        useTargetMessageIdKey: Boolean = false,
    ): MessageRow {
        val targetField = if (useTargetMessageIdKey) "targetMessageId" else "messageId"
        val actionField = action?.let { ""","action":"$it"""" }.orEmpty()
        return MessageRow(
            messageId = id,
            conversationId = "convo-1",
            groupId = byteArrayOf(1),
            epoch = 1L,
            seq = seq,
            senderDid = senderDid,
            senderDeviceId = "dev-1",
            plaintextJson = """{"version":1,"messageType":"reaction","$targetField":"$targetMessageId","emoji":"$emoji"$actionField}""",
            createdAtMs = createdAtMs,
            isOwn = false,
        )
    }

    private data class LegacyParsedRow(
        val targetMessageId: String,
        val emoji: String,
        val action: String,
        val canonicalSender: String,
    )

    private fun parseLegacyRow(row: MessageRow): LegacyParsedRow? {
        val obj = runCatching { json.parseToJsonElement(row.plaintextJson).jsonObject }.getOrNull()
        val targetMessageId =
            obj
                ?.let { it["messageId"] ?: it["targetMessageId"] }
                ?.jsonPrimitive
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() }
        val emoji =
            obj
                ?.get("emoji")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() }
        val canonicalSender = MlsSdkManager.stripDidFragment(row.senderDid).takeIf { it.isNotBlank() }
        return if (targetMessageId != null && emoji != null && canonicalSender != null) {
            val action = obj["action"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "add"
            LegacyParsedRow(targetMessageId, emoji, action, canonicalSender)
        } else {
            null
        }
    }

    /** Reference implementation of the original O(R^2) list-based hydration logic. */
    private fun legacyHydrate(
        existing: List<ReactionEntity>,
        conversationId: String,
        rows: List<MessageRow>,
    ): List<ReactionEntity> {
        val current = existing.toMutableList()
        val ordered = rows.sortedWith(compareBy<MessageRow> { it.seq }.thenBy { it.createdAtMs })
        for (row in ordered) {
            val parsed = parseLegacyRow(row) ?: continue
            current.removeAll {
                it.messageId == parsed.targetMessageId &&
                    it.emoji == parsed.emoji &&
                    MlsSdkManager.canonicalDidEquals(it.senderDid, parsed.canonicalSender)
            }
            if (parsed.action != "remove") {
                current +=
                    ReactionEntity(
                        id = row.seq.takeIf { it > 0L } ?: row.createdAtMs,
                        messageId = parsed.targetMessageId,
                        conversationId = conversationId,
                        senderDid = parsed.canonicalSender,
                        emoji = parsed.emoji,
                        action = "add",
                        createdAt = Date(row.createdAtMs),
                    )
            }
        }
        return current
    }

    @Test
    fun `hydrates add, duplicate add, remove, out-of-order seq, and mixed DID fragments identically to legacy`() =
        runBlocking {
            val manager = testManager()
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            manager.setActiveClientForTesting(client, "did:plc:alice")

            val rows =
                listOf(
                    // Out-of-order seq: remove at seq 5 arrives before add at seq 2
                    reactionRow("r5", "m1", "👍", "did:plc:bob#dev-b", seq = 5L, createdAtMs = 5000L, action = "remove"),
                    reactionRow("r2", "m1", "👍", "did:plc:bob#dev-a", seq = 2L, createdAtMs = 2000L, action = "add"),
                    // Missing action defaults to "add", targetMessageId fallback works
                    reactionRow(
                        "r1",
                        "m1",
                        "❤️",
                        "did:plc:alice#phone",
                        seq = 1L,
                        createdAtMs = 1000L,
                        action = null,
                        useTargetMessageIdKey = true,
                    ),
                    // Duplicate add from sibling device fragment updates id & timestamp and moves to end
                    reactionRow("r4", "m1", "❤️", "did:plc:alice", seq = 4L, createdAtMs = 4000L, action = "ADD"),
                    // Same seq tie-break by createdAtMs: later createdAtMs wins
                    reactionRow("r3b", "m2", "🔥", "DID:WEB:Example.COM#laptop", seq = 3L, createdAtMs = 3500L, action = "remove"),
                    reactionRow("r3a", "m2", "🔥", "did:web:example.com#phone", seq = 3L, createdAtMs = 3000L, action = "add"),
                    // Re-add after remove on same key
                    reactionRow("r6", "m2", "🔥", "did:web:example.com", seq = 6L, createdAtMs = 6000L, action = "add"),
                    // Distinct emoji from same sender stays intact
                    reactionRow("r7", "m1", "🎉", "did:plc:bob", seq = 7L, createdAtMs = 7000L, action = "add"),
                    // Malformed JSON and blank sender are skipped safely
                    MessageRow(
                        messageId = "r-bad-json",
                        conversationId = "convo-1",
                        groupId = byteArrayOf(1),
                        epoch = 1L,
                        seq = 8L,
                        senderDid = "did:plc:carol",
                        senderDeviceId = "dev-1",
                        plaintextJson = "not-json",
                        createdAtMs = 8000L,
                        isOwn = false,
                    ),
                    reactionRow("r-blank-sender", "m1", "😂", "   ", seq = 9L, createdAtMs = 9000L, action = "add"),
                )

            every { client.listMessages("convo-1", null, 100u) } returns rows

            manager.getMessagesSnapshot("convo-1")
            val actual = manager.observeReactions("convo-1").first()
            val expected = legacyHydrate(emptyList(), "convo-1", rows)

            assertEquals(expected, actual)
            assertEquals(
                listOf("m1:❤️:did:plc:alice", "m2:🔥:did:web:example.com", "m1:🎉:did:plc:bob"),
                actual.map { "${it.messageId}:${it.emoji}:${it.senderDid}" },
            )
        }

    @Test
    fun `optimistic sendReaction add and remove reconcile cleanly with indexed snapshot hydration`() =
        runBlocking {
            val manager = testManager()
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            manager.setActiveClientForTesting(client, "did:plc:alice#device-1")

            // Optimistic add
            manager.sendReaction(conversationId = "convo-1", messageId = "m1", emoji = "👍", remove = false)
            val afterOptimisticAdd = manager.observeReactions("convo-1").first()
            assertEquals(1, afterOptimisticAdd.size)
            assertEquals("did:plc:alice", afterOptimisticAdd.single().senderDid)
            assertEquals("👍", afterOptimisticAdd.single().emoji)

            // Snapshot hydrates with authoritative seq for Alice + Bob's reaction
            val snapshotRows =
                listOf(
                    reactionRow("r10", "m1", "👍", "did:plc:alice#device-1", seq = 10L, createdAtMs = 10_000L, action = "add"),
                    reactionRow("r11", "m1", "❤️", "did:plc:bob#device-2", seq = 11L, createdAtMs = 11_000L, action = "add"),
                )
            every { client.listMessages("convo-1", null, 100u) } returns snapshotRows
            manager.getMessagesSnapshot("convo-1")

            val afterSnapshot = manager.observeReactions("convo-1").first()
            assertEquals(2, afterSnapshot.size)
            assertEquals(10L, afterSnapshot.first { it.senderDid == "did:plc:alice" }.id)

            // Optimistic remove removes Alice's reaction while preserving Bob's
            manager.sendReaction(conversationId = "convo-1", messageId = "m1", emoji = "👍", remove = true)
            val afterOptimisticRemove = manager.observeReactions("convo-1").first()
            assertEquals(1, afterOptimisticRemove.size)
            assertEquals("did:plc:bob", afterOptimisticRemove.single().senderDid)

            // Subsequent snapshot with Alice's remove row keeps Bob's reaction only
            val nextSnapshotRows =
                snapshotRows +
                    reactionRow("r12", "m1", "👍", "did:plc:alice#device-1", seq = 12L, createdAtMs = 12_000L, action = "remove")
            every { client.listMessages("convo-1", null, 100u) } returns nextSnapshotRows
            manager.getMessagesSnapshot("convo-1")

            val finalReactions = manager.observeReactions("convo-1").first()
            assertEquals(1, finalReactions.size)
            assertEquals("did:plc:bob", finalReactions.single().senderDid)

            // Closing active client clears both flow and internal reaction index
            manager.closeActiveClient()
            assertTrue(manager.observeReactions("convo-1").first().isEmpty())
        }

    @Test
    fun `hydrates iOS nested reaction payloads and emits iOS-compatible nested reaction JSON on send`() =
        runBlocking {
            val manager = testManager()
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            val sentJsonSlot = slot<String>()
            every { client.sendMessage("convo-1", any(), capture(sentJsonSlot)) } returns mockk(relaxed = true)
            manager.setActiveClientForTesting(client, "did:plc:alice")

            manager.sendReaction(conversationId = "convo-1", messageId = "m1", emoji = "🎉", remove = false)
            val sentObj = json.parseToJsonElement(sentJsonSlot.captured).jsonObject
            val nestedSent = sentObj["reaction"]?.jsonObject
            assertEquals("m1", nestedSent?.get("messageId")?.jsonPrimitive?.contentOrNull)
            assertEquals("🎉", nestedSent?.get("emoji")?.jsonPrimitive?.contentOrNull)
            assertEquals("add", nestedSent?.get("action")?.jsonPrimitive?.contentOrNull)

            val iosNestedRows =
                listOf(
                    MessageRow(
                        messageId = "r-ios-1",
                        conversationId = "convo-1",
                        groupId = byteArrayOf(1),
                        epoch = 1L,
                        seq = 20L,
                        senderDid = "did:plc:bob#ios-phone",
                        senderDeviceId = "ios-phone",
                        plaintextJson =
                            """{"version":1,"messageType":"reaction",""" +
                                """"reaction":{"messageId":"m1","emoji":"❤️","action":"add"}}""",
                        createdAtMs = 20_000L,
                        isOwn = false,
                    ),
                    MessageRow(
                        messageId = "r-ios-2",
                        conversationId = "convo-1",
                        groupId = byteArrayOf(1),
                        epoch = 1L,
                        seq = 21L,
                        senderDid = "did:plc:alice#ios-ipad",
                        senderDeviceId = "ios-ipad",
                        plaintextJson =
                            """{"version":1,"messageType":"reaction",""" +
                                """"reaction":{"messageId":"m1","emoji":"🎉","action":"remove"}}""",
                        createdAtMs = 21_000L,
                        isOwn = true,
                    ),
                )
            every { client.listMessages("convo-1", null, 100u) } returns iosNestedRows

            val visibleMessages = manager.getMessagesSnapshot("convo-1")
            assertTrue("Reaction rows must never appear as chat messages", visibleMessages.isEmpty())

            val hydrated = manager.observeReactions("convo-1").first()
            assertEquals(1, hydrated.size)
            assertEquals("did:plc:bob", hydrated.single().senderDid)
            assertEquals("❤️", hydrated.single().emoji)
        }

    private fun messageRow(
        id: String,
        seq: Long,
        senderDid: String,
        plaintextJson: String,
    ): MessageRow =
        MessageRow(
            messageId = id,
            conversationId = "convo-1",
            groupId = byteArrayOf(1),
            epoch = 1L,
            seq = seq,
            senderDid = senderDid,
            senderDeviceId = "dev-1",
            plaintextJson = plaintextJson,
            createdAtMs = seq * 1_000L,
            isOwn = false,
        )

    @Test
    fun `applies chronological same-sender edits in place and rejects spoofed cross-sender edits`() =
        runBlocking {
            val manager = testManager()
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            manager.setActiveClientForTesting(client, "did:plc:alice")

            val initial =
                messageRow(
                    id = "m1",
                    seq = 1L,
                    senderDid = "did:plc:bob#dev-1",
                    plaintextJson = """{"version":1,"messageType":"text","text":"initial typo","replyTo":{"messageId":"m0"}}""",
                )
            every { client.listMessages("convo-1", null, 100u) } returns listOf(initial)
            val firstSnapshot = manager.getMessagesSnapshot("convo-1")
            assertEquals(1, firstSnapshot.size)

            val editedRows =
                listOf(
                    initial,
                    messageRow(
                        id = "e1",
                        seq = 4L,
                        senderDid = "did:plc:bob#dev-2",
                        plaintextJson =
                            """{"version":1,"messageType":"edit",""" +
                                """"edit":{"targetMessageId":"m1","newText":"final fixed text"}}""",
                    ),
                    messageRow(
                        id = "e0",
                        seq = 2L,
                        senderDid = "did:plc:bob#dev-1",
                        plaintextJson = """{"version":1,"messageType":"edit","edit":{"targetMessageId":"m1","newText":"first edit"}}""",
                    ),
                    messageRow(
                        id = "e-spoof",
                        seq = 5L,
                        senderDid = "did:plc:mallory",
                        plaintextJson = """{"version":1,"messageType":"edit","edit":{"targetMessageId":"m1","newText":"spoofed"}}""",
                    ),
                )
            every { client.listMessages("convo-1", null, 100u) } returns editedRows
            val secondSnapshot = manager.getMessagesSnapshot("convo-1")
            assertEquals(1, secondSnapshot.size)
            val parsedM1 = parseMlsPayload(secondSnapshot.single().displayText)
            assertEquals(ParsedMlsMessage.PlainText("final fixed text"), parsedM1.message)
            assertEquals("m0", parsedM1.replyTo?.messageId)
            assertTrue(firstSnapshot.single() != secondSnapshot.single())
        }

    @Test
    fun `filters all iOS and future control payloads while advancing read cursor`() =
        runBlocking {
            val manager = testManager()
            val client = mockk<CatbirdMlsClient>(relaxed = true)
            manager.setActiveClientForTesting(client, "did:plc:alice")

            val rows =
                listOf(
                    messageRow("m1", 1L, "did:plc:bob", """{"version":1,"messageType":"text","text":"hello"}"""),
                    messageRow(
                        "c-ack",
                        6L,
                        "did:plc:bob",
                        """{"version":1,"messageType":"deliveryAck","deliveryAck":{"messageId":"m1"}}""",
                    ),
                    messageRow("c-typ", 7L, "did:plc:bob", """{"version":1,"messageType":"typing","typing":{"isTyping":true,"ts":7000}}"""),
                    messageRow("c-rr", 8L, "did:plc:bob", """{"version":1,"messageType":"readReceipt","readReceipt":{"messageId":"m1"}}"""),
                    messageRow("c-fut", 9L, "did:plc:bob", """{"version":1,"messageType":"futureProtocolOp","text":"should not render"}"""),
                )
            every { client.listMessages("convo-1", null, 100u) } returns rows
            val snapshot = manager.getMessagesSnapshot("convo-1")
            assertEquals(1, snapshot.size)
            assertEquals("m1", snapshot.single().messageID)

            manager.markConversationRead("convo-1")
            verify(exactly = 1) { client.acknowledgeEntriesUpTo("convo-1", 9L) }
            verify(exactly = 1) { client.advanceReadState("convo-1", 9uL) }
        }
}
