package blue.catbird.mls

import blue.catbird.petrel.runtime.subscription.CborFrame
import blue.catbird.petrel.runtime.subscription.parseBinaryFrame
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CanonicalSubscriptionBinaryFrameTest {
    // {op: 1, t: "#x"}, followed by an empty map body.
    private val frame = byteArrayOf(0xa2.toByte(), 0x62, 0x6f, 0x70, 0x01, 0x61, 0x74, 0x62, 0x23, 0x78, 0xa0.toByte())

    @Test
    fun `shared parser accepts exactly two complete CBOR items`() {
        assertNotNull(parseBinaryFrame(frame))
    }

    @Test
    fun `shared parser rejects bytes after message body`() {
        assertNull(parseBinaryFrame(frame + byteArrayOf(0x00)))
    }

    @Test
    fun `shared parser rejects bytes after error body`() {
        val errorFrame = frame.copyOf().also { it[4] = 0x20 }
        assertNotNull(parseBinaryFrame(errorFrame) as? CborFrame.Error)
        assertNull(parseBinaryFrame(errorFrame + byteArrayOf(0x00)))
    }

    @Test
    fun `shared compatibility parser preserves nested type and raw byte string`() {
        // A generic parser probe, not a canonical event schema: {nested: {$type:
        // "#inner", bytes: h'0080ff01'}}. No production encoder is replaced here.
        val body = byteArrayOf(
            0xa1.toByte(), 0x66, 0x6e, 0x65, 0x73, 0x74, 0x65, 0x64,
            0xa2.toByte(), 0x65, 0x24, 0x74, 0x79, 0x70, 0x65,
            0x66, 0x23, 0x69, 0x6e, 0x6e, 0x65, 0x72,
            0x65, 0x62, 0x79, 0x74, 0x65, 0x73,
            0x44, 0x00, 0x80.toByte(), 0xff.toByte(), 0x01,
        )
        val parsed = parseBinaryFrame(frame.copyOf(frame.size - 1) + body) as CborFrame.Message
        val nested = parsed.payload.getValue("nested").jsonObject
        assertEquals("#inner", nested.getValue("\$type").jsonPrimitive.content)
        assertEquals("AID/AQ==", nested.getValue("bytes").jsonObject.getValue("\$bytes").jsonPrimitive.content)
    }
}
