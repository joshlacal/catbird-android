package blue.catbird.mls

import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.feature.chat.MlsPayloadParseCache
import blue.catbird.feature.chat.toChatItem
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class MlsReactionAndPayloadBenchmarkTest {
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

    private fun buildReactionRows(count: Int): List<MessageRow> {
        val emojis = listOf("👍", "❤️", "😂", "🔥", "🎉", "😮", "😢")
        val rows = ArrayList<MessageRow>(count)
        for (i in 0 until count) {
            val msgIdx = i % 20
            val senderIdx = i % 15
            val emoji = emojis[i % emojis.size]
            val action = if (i % 7 == 0 && i > 20) "remove" else "add"
            val fragment = if (i % 2 == 0) "#dev-${i % 3}" else ""
            val seq = ((count - i).toLong() * 37L) % (count * 2L) + 1L
            rows +=
                MessageRow(
                    messageId = "rx-$i",
                    conversationId = "bench-convo",
                    groupId = byteArrayOf(1),
                    epoch = 1L,
                    seq = seq,
                    senderDid = "did:plc:user$senderIdx$fragment",
                    senderDeviceId = "dev-${i % 3}",
                    plaintextJson =
                        """{"version":1,"messageType":"reaction","messageId":"msg-$msgIdx",""" +
                            """"emoji":"$emoji","action":"$action","text":"$emoji"}""",
                    createdAtMs = 1_700_000_000_000L + i * 100L,
                    isOwn = senderIdx == 0,
                )
        }
        return rows
    }

    private fun buildJsonMessages(count: Int): List<MessageEntity> {
        val now = 1_700_000_000_000L
        return List(count) { i ->
            val payload =
                when (i % 10) {
                    0 ->
                        """{"version":1,"messageType":"text","text":"Photo caption $i",""" +
                            """"embed":{"type":"image","data":{"blob_id":"blob-$i",""" +
                            """"key":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",""" +
                            """"iv":"AAAAAAAAAAAAAAAA",""" +
                            """"sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",""" +
                            """"content_type":"image/jpeg","size":123456,"width":1080,"height":720,"alt_text":"Alt $i"}}}"""
                    1, 2 ->
                        """{"version":1,"messageType":"text","text":"Reply message body number $i with some realistic chat text",""" +
                            """"replyTo":{"messageId":"msg-${(i - 1).coerceAtLeast(0)}"}}"""
                    else ->
                        """{"version":1,"messageType":"text","text":"Hello group chat! This is message #$i with realistic length."}"""
                }
            MessageEntity(
                messageID = "msg-$i",
                currentUserDID = "did:plc:user0",
                conversationID = "bench-convo",
                senderDID = "did:plc:user${i % 15}#dev1",
                plaintext = payload,
                contentType = "text",
                sentAt = Date(now + i * 1000L),
                epoch = 1L,
                sequenceNumber = i.toLong() + 1L,
                isDelivered = true,
                isSent = (i % 15) == 0,
            )
        }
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

    /** Legacy O(R^2) hydration that previously ran entirely inside synchronized(clientLock). */
    private fun legacyHydrateInsideLock(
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

    private fun medianMs(samplesNanos: List<Long>): Double {
        val sorted = samplesNanos.sorted()
        val mid = sorted.size / 2
        val medianNs = if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid].toDouble()
        return medianNs / 1_000_000.0
    }

    @Test
    fun `benchmark reaction hydration lock-hold duration`() {
        val manager = testManager()
        val client = mockk<CatbirdMlsClient>(relaxed = true)
        manager.setActiveClientForTesting(client, "did:plc:user0")

        for (reactionCount in listOf(200, 500)) {
            val rows = buildReactionRows(reactionCount)
            every { client.listMessages("bench-convo", null, 500u) } returns rows

            repeat(15) {
                legacyHydrateInsideLock(emptyList(), "bench-convo", rows)
                val parsed = manager.parseReactionOperations("bench-convo", rows)
                manager.applyParsedReactionsLocked("bench-convo", parsed)
                manager.getMessagesSnapshot("bench-convo", limit = 500)
            }

            val legacyLockMs =
                medianMs(
                    List(15) {
                        val start = System.nanoTime()
                        legacyHydrateInsideLock(emptyList(), "bench-convo", rows)
                        System.nanoTime() - start
                    },
                )
            val newLockMs =
                medianMs(
                    List(15) {
                        val parsed = manager.parseReactionOperations("bench-convo", rows)
                        val start = System.nanoTime()
                        manager.applyParsedReactionsLocked("bench-convo", parsed)
                        System.nanoTime() - start
                    },
                )
            val newSnapshotMs =
                medianMs(
                    List(15) {
                        val start = System.nanoTime()
                        manager.getMessagesSnapshot("bench-convo", limit = 500)
                        System.nanoTime() - start
                    },
                )
            println(
                "BENCH_POSTFIX reaction_$reactionCount " +
                    "legacy_lock_ms=${"%.3f".format(legacyLockMs)} " +
                    "new_lock_ms=${"%.3f".format(newLockMs)} " +
                    "new_snapshot_total_ms=${"%.3f".format(newSnapshotMs)}",
            )
            assertTrue(
                "Expected clientLock hold time for $reactionCount reactions to drop significantly " +
                    "(legacy=${"%.3f".format(legacyLockMs)}ms, new=${"%.3f".format(newLockMs)}ms)",
                newLockMs < legacyLockMs * 0.25,
            )
        }
    }

    @Test
    fun `benchmark timeline remap latency for 200 JSON messages across 50 updates`() {
        val allMessages = buildJsonMessages(250).asReversed() // newest first
        val senderNames = (0 until 15).associate { "did:plc:user$it" to "User $it" }

        repeat(15) {
            val warmupCache = MlsPayloadParseCache()
            for (u in 0 until 50) {
                val window = allMessages.subList(50 - u, 250 - u).asReversed()
                window.map { it.toChatItem("did:plc:user0", senderNames) }
                window.map { it.toChatItem("did:plc:user0", senderNames, warmupCache) }
            }
        }

        val uncachedSamples = ArrayList<Long>(15)
        val cachedSamples = ArrayList<Long>(15)
        repeat(15) {
            val startUncached = System.nanoTime()
            for (u in 0 until 50) {
                val window = allMessages.subList(50 - u, 250 - u).asReversed()
                window.map { it.toChatItem("did:plc:user0", senderNames) }
            }
            uncachedSamples += System.nanoTime() - startUncached

            val cache = MlsPayloadParseCache()
            val startCached = System.nanoTime()
            for (u in 0 until 50) {
                val window = allMessages.subList(50 - u, 250 - u).asReversed()
                window.map { it.toChatItem("did:plc:user0", senderNames, cache) }
            }
            cachedSamples += System.nanoTime() - startCached
        }
        val uncachedMs = medianMs(uncachedSamples)
        val cachedMs = medianMs(cachedSamples)
        println(
            "BENCH_POSTFIX timeline_remap_200x50 " +
                "uncached_ms=${"%.3f".format(uncachedMs)} " +
                "cached_ms=${"%.3f".format(cachedMs)}",
        )
        assertTrue(
            "Expected cached 200x50 timeline remap to be significantly faster " +
                "(uncached=${"%.3f".format(uncachedMs)}ms, cached=${"%.3f".format(cachedMs)}ms)",
            cachedMs < uncachedMs * 0.5,
        )
    }
}
