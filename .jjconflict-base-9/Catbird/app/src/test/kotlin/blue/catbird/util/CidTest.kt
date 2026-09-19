package blue.catbird.util

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CidTest {

    @Test
    fun `empty record has known dag-cbor and cid`() {
        // DAG-CBOR of {} is a single byte 0xa0 (empty map).
        val empty = buildJsonObject { }
        val cbor = DagCbor.encode(empty)
        assertTrue(cbor.contentEquals(byteArrayOf(0xA0.toByte())))

        val cid = Cid.compute(empty)
        // Known vector: sha256(0xa0) → bafyreigbtj4x7ip5legnfznufuopl4sg4knzc2cof6duas4b3q2fy6swua
        assertEquals("bafyreigbtj4x7ip5legnfznufuopl4sg4knzc2cof6duas4b3q2fy6swua", cid)
        // Base32 of single byte 0xa0 is "ua"
        assertEquals("ua", Base32.encode(byteArrayOf(0xA0.toByte())))
    }

    @Test
    fun `cid is deterministic and well-formed`() {
        val record = buildJsonObject {
            put("\$type", "app.bsky.feed.post")
            put("text", "hello world")
            put("createdAt", "2026-01-01T00:00:00.000Z")
        }
        val cid1 = Cid.compute(record)
        val cid2 = Cid.compute(record)
        assertEquals(cid1, cid2)

        // 'b' + base32 → decodes to version(1) + codec(0x71) + multihash
        val raw = Base32.decode(cid1.substring(1))
        assertEquals(1, raw[0].toInt())       // version
        assertEquals(0x71, raw[1].toInt())    // dag-cbor
        assertEquals(0x12, raw[2].toInt())    // sha2-256
        assertEquals(32, raw[3].toInt())      // digest length
        assertEquals(36, raw.size)            // 4 prefix + 32 digest
    }

    @Test
    fun `map keys sorted canonically`() {
        // 'b' (1 byte) sorts before 'aa' (2 bytes) regardless of bytewise order
        val record = buildJsonObject {
            put("aa", 1)
            put("b", 2)
        }
        val cbor = DagCbor.encode(record)
        // Map(2) 0xa2, then "b" byte-string 0x61 'b' 0x02, then "aa" 0x62 0x61 0x61 0x01
        val expected = byteArrayOf(
            0xA2.toByte(),
            0x61.toByte(), 'b'.code.toByte(), 0x02,
            0x62.toByte(), 'a'.code.toByte(), 'a'.code.toByte(), 0x01
        )
        assertTrue(cbor.contentEquals(expected))
    }
}
