package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsProtocolEventPayload
import blue.catbird.petrel.generated.BlueCatbirdChatDefsSubscriptionMessage
import io.ktor.websocket.Frame
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Exercises the frame consumer used by DefaultSubscriptionSocketFactory. */
class CanonicalSubscriptionFrameFlowTest {
    @Test
    fun `actual server envelope frame reaches generated nested payload`() = runTest {
        val messages = decodeSubscriptionFrames(flowOf(Frame.Binary(true, fixture("event-envelope.cbor")))).toList()
        assertEquals(1, messages.size)
        val envelope = (messages.single() as BlueCatbirdChatDefsSubscriptionMessage.EventEnvelope).value
        assertEquals("synthetic-previous-cursor", envelope.previousCursor)
        assertEquals("synthetic-current-cursor", envelope.cursor)
        assertEquals("2026-09-05T19:36:21.676Z", envelope.createdAt.value)
        val payload = (envelope.payload as BlueCatbirdChatDefsProtocolEventPayload.MessageAvailableEvent).value
        assertEquals("11111111-1111-4111-8111-111111111111", payload.conversationId)
        assertEquals(4, payload.seq)
    }

    @Test
    fun `actual server typing frame is an uncursored generated typing variant`() = runTest {
        val messages = decodeSubscriptionFrames(flowOf(Frame.Binary(true, fixture("typing-event.cbor")))).toList()
        assertEquals(1, messages.size)
        val typing = (messages.single() as BlueCatbirdChatDefsSubscriptionMessage.TypingEvent).value
        assertEquals("33333333-3333-4333-8333-333333333333", typing.typingId)
        assertEquals("11111111-1111-4111-8111-111111111111", typing.conversationId)
        assertEquals("22222222-2222-4222-8222-222222222222", typing.actorDeviceId)
        assertEquals("did:plc:aaaaaaaaaaaaaaaaaaaaaaaa", typing.actorDid.toString())
        assertEquals("2026-09-05T19:36:29.676Z", typing.expiresAt.value)
        assertTrue(typing.isTyping)
    }

    @Test
    fun `text JSON is a protocol error and emits no message`() = runTest {
        assertRejected(Frame.Text(fixture("event-envelope.json").decodeToString()))
    }

    @Test
    fun `malformed truncated trailing and oversized frames emit nothing`() = runTest {
        val bytes = fixture("event-envelope.cbor")
        for (invalid in listOf(byteArrayOf(), byteArrayOf(0xff.toByte()), bytes.copyOf(bytes.size - 1), bytes + 0x00, ByteArray(5_000_001))) {
            assertRejected(Frame.Binary(true, invalid))
        }
    }

    @Test
    fun `unsupported full reference is rejected instead of normalized to a supported fragment`() = runTest {
        val bytes = fixture("event-envelope.cbor")
        assertRejected(Frame.Binary(true, replaceAscii(bytes, "blue.catbird.chat.defs#eventEnvelope", "blue.catbird.chat.evil#eventEnvelope")))
    }

    @Test
    fun `unsupported nested payload fails before an envelope is emitted`() = runTest {
        val bytes = fixture("event-envelope.cbor")
        assertRejected(Frame.Binary(true, replaceAscii(bytes, "#messageAvailableEvent", "#messageAvailableOther")))
    }

    @Test
    fun `server error frame and unsupported opcode fail the stream`() = runTest {
        // {op:-1} + {} and {op:2} + {}, without any cursor-bearing message.
        assertRejected(Frame.Binary(true, byteArrayOf(0xa1.toByte(), 0x62, 0x6f, 0x70, 0x20, 0xa0.toByte())))
        assertRejected(Frame.Binary(true, byteArrayOf(0xa1.toByte(), 0x62, 0x6f, 0x70, 0x02, 0xa0.toByte())))
    }

    @Test
    fun `control frames do not turn into application messages`() = runTest {
        val messages = decodeSubscriptionFrames(flowOf(
            Frame.Ping(byteArrayOf()),
            Frame.Pong(byteArrayOf()),
            Frame.Binary(true, fixture("typing-event.cbor")),
        )).toList()
        assertEquals(1, messages.size)
        assertTrue(messages.single() is BlueCatbirdChatDefsSubscriptionMessage.TypingEvent)
    }

    private suspend fun assertRejected(frame: Frame) {
        val emitted = mutableListOf<Any>()
        try {
            decodeSubscriptionFrames(flowOf(frame)).collect { emitted += it }
            fail("Expected invalid subscription frame to fail the stream")
        } catch (_: CanonicalSubscriptionProtocolException) {
            assertTrue("Rejected frames must not reach downstream effects", emitted.isEmpty())
        }
    }
}

internal fun fixture(name: String): ByteArray =
    checkNotNull(CanonicalSubscriptionFrameFlowTest::class.java.getResourceAsStream("/canonical-subscription/$name")) {
        "Missing frozen server fixture $name"
    }.use { it.readBytes() }

internal fun replaceAscii(bytes: ByteArray, old: String, replacement: String): ByteArray {
    require(old.length == replacement.length)
    val needle = old.encodeToByteArray()
    val offset = (0..bytes.size - needle.size).first { at ->
        needle.indices.all { bytes[at + it] == needle[it] }
    }
    return bytes.copyOf().also { replacement.encodeToByteArray().copyInto(it, offset) }
}
