package blue.catbird.feature.chat.voice

import blue.catbird.mls.MLSReplyRef
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceFormattingAndPayloadTest {
    @Test
    fun formatVoiceDurationFormatsMinutesAndSecondsAndClampsNegative() {
        assertEquals("0:00", formatVoiceDuration(-1_000L))
        assertEquals("0:00", formatVoiceDuration(0L))
        assertEquals("0:05", formatVoiceDuration(5_400L))
        assertEquals("1:23", formatVoiceDuration(83_900L))
        assertEquals("5:00", formatVoiceDuration(300_000L))
    }

    @Test
    fun normalizeWaveformHandlesEmptyAndResamplesAndClamps() {
        val empty = normalizeWaveform(emptyList(), targetBars = 12)
        assertEquals(12, empty.size)
        assertTrue(empty.all { it in 0.08f..1.0f })

        val samples = listOf(0f, 0.25f, 0.5f, Float.NaN, 1.4f, 0.1f)
        val normalized = normalizeWaveform(samples, targetBars = 4)
        assertEquals(4, normalized.size)
        assertTrue(normalized.all { it in 0.08f..1.0f })
        assertEquals(1.0f, normalized.maxOrNull() ?: 0f, 0.001f)
    }

    @Test
    fun normalizeWaveformReturnsEmptyForNonPositiveTarget() {
        assertTrue(normalizeWaveform(listOf(0.5f), targetBars = 0).isEmpty())
        assertTrue(normalizeWaveform(listOf(0.5f), targetBars = -3).isEmpty())
    }

    @Test
    fun computePcmRmsLevelHandlesSilenceAndFullScale() {
        assertEquals(0f, computePcmRmsLevel(ShortArray(0)), 0.0001f)
        assertEquals(0f, computePcmRmsLevel(ShortArray(64)), 0.0001f)

        val loud = ShortArray(64) { Short.MAX_VALUE }
        assertEquals(1f, computePcmRmsLevel(loud), 0.0001f)

        val quiet = ShortArray(64) { 1_000 }
        val level = computePcmRmsLevel(quiet)
        assertTrue("Expected quiet RMS in (0, 0.5), got $level", level > 0f && level < 0.5f)
    }

    @Test
    fun pcmBytesToShortArrayDecodesLittleEndianAndIgnoresTrailingByte() {
        val bytes =
            byteArrayOf(
                0x00,
                0x00, // 0
                0x01,
                0x00, // 1
                0xFF.toByte(),
                0x7F, // 32767
                0x00,
                0x80.toByte(), // -32768
                0xAA.toByte(), // trailing odd byte ignored
            )
        assertArrayEquals(shortArrayOf(0, 1, 32_767, -32_768), pcmBytesToShortArray(bytes))
    }

    @Test
    fun seekAndPositionHelpersClampBounds() {
        assertEquals(0, seekSampleOffset(-0.2f, 1_000))
        assertEquals(500, seekSampleOffset(0.5f, 1_000))
        assertEquals(1_000, seekSampleOffset(1.5f, 1_000))
        assertEquals(0, seekSampleOffset(Float.NaN, 1_000))
        assertEquals(0, seekSampleOffset(0.5f, 0))

        assertEquals(0L, positionMsForProgress(10_000L, -1f))
        assertEquals(2_500L, positionMsForProgress(10_000L, 0.25f))
        assertEquals(10_000L, positionMsForProgress(10_000L, 2f))
    }

    @Test
    fun encodeAndParseVoiceEmbedRoundTripsSnakeCaseWireFormat() {
        val embed =
            MLSAudioEmbedData(
                blobId = "at://did:plc:abc/space/1|did:plc:abc|bafy123",
                key = "a2V5",
                iv = "aXY=",
                sha256 = "deadbeef",
                contentType = VOICE_CONTENT_TYPE,
                size = 4_096L,
                durationMs = 2_450L,
                waveform = listOf(0.1f, 0.5f, 0.9f),
                transcript = "Hello",
            )
        val json = encodeVoiceMessagePayload(embed, caption = "", replyTo = MLSReplyRef("msg-42"))
        assertTrue(json.contains(""""blob_id""""))
        assertTrue(json.contains(""""content_type""""))
        assertTrue(json.contains(""""duration_ms""""))
        assertTrue(json.contains(""""type":"audio""""))

        val parsed = parseVoiceEmbed(json)
        assertNotNull(parsed)
        assertEquals(embed, parsed)
    }

    @Test
    fun parseVoiceEmbedRejectsNonAudioOrMalformedPayloads() {
        assertNull(parseVoiceEmbed("plain text message"))
        assertNull(parseVoiceEmbed("{not valid json"))
        assertNull(parseVoiceEmbed("""{"version":1,"messageType":"image","embed":{"type":"image","data":{}}}"""))
        assertNull(
            parseVoiceEmbed(
                """{"version":1,"messageType":"audio","embed":{"type":"audio","data":{"blob_id":"","key":"k","iv":"i","sha256":"s"}}}""",
            ),
        )
    }
}
