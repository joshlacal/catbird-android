package blue.catbird.feature.composer

import blue.catbird.domain.model.DraftPost
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.feature.composer.state.VideoCaptionRules.Reason
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class VideoLimitsAndCaptionRulesTest {
    @Test
    fun `video limits accept exactly the cap and reject one past it`() {
        val okSize = 1_000_000L
        val okDuration = 1_000L
        assertNull(PostComposerViewModel.videoLimitError(DraftPost.MAX_VIDEO_DURATION_MS, okSize))
        assertNull(PostComposerViewModel.videoLimitError(okDuration, DraftPost.MAX_VIDEO_SIZE_BYTES))
        assertEquals(
            "Videos must be 10 minutes or shorter.",
            PostComposerViewModel.videoLimitError(DraftPost.MAX_VIDEO_DURATION_MS + 1, okSize),
        )
        assertEquals(
            "Videos must be 300 MB or smaller.",
            PostComposerViewModel.videoLimitError(okDuration, DraftPost.MAX_VIDEO_SIZE_BYTES + 1),
        )
        // Upstream caps: 10 min / 300 MB (ISO). The former held-low 3 min / 100 MB no longer binds.
        assertEquals(600_000L, DraftPost.MAX_VIDEO_DURATION_MS)
        assertEquals(300_000_000L, DraftPost.MAX_VIDEO_SIZE_BYTES)
        assertNull(PostComposerViewModel.videoLimitError(600_000L, 300_000_000L))
        assertNull(PostComposerViewModel.videoLimitError(180_001L, 100_000_001L))
        assertNull(PostComposerViewModel.videoLimitError(61_000L, 51L * 1024 * 1024))
    }

    private val vtt =
        """
        WEBVTT

        00:00.000 --> 00:01.000
        Hi

        """.trimIndent().toByteArray()

    private val srt =
        """
        1
        00:00:00,000 --> 00:00:01,000
        Hi

        """.trimIndent().toByteArray()

    private data class Case(
        val name: String,
        val existing: List<VideoCaption> = emptyList(),
        val lang: String = "en",
        val displayName: String? = "subs.vtt",
        val mime: String? = null,
        val bytes: ByteArray,
        val expected: Reason?,
    )

    @Test
    fun `caption validation table`() {
        val twenty = (1..20).map { VideoCaption(lang = "x$it".take(3).padEnd(2, 'a'), vttUri = "file:///$it.vtt") }
        val cases =
            listOf(
                Case("valid by extension", bytes = vtt, expected = null),
                Case("valid by mime only", displayName = "subs", mime = "text/vtt", bytes = vtt, expected = null),
                Case("valid with BOM", bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + vtt, expected = null),
                Case("valid header with description", bytes = "WEBVTT - title\n".toByteArray(), expected = null),
                Case("valid region subtag", lang = "pt-BR", bytes = vtt, expected = null),
                Case("valid script subtag", lang = "zh-Hant", bytes = vtt, expected = null),
                Case("srt rejected", displayName = "subs.srt", mime = "application/x-subrip", bytes = vtt, expected = Reason.NOT_VTT),
                Case("missing header", bytes = srt, expected = Reason.MISSING_HEADER),
                Case("header prefix only", bytes = "WEBVTTX\n".toByteArray(), expected = Reason.MISSING_HEADER),
                Case("empty file", bytes = ByteArray(0), expected = Reason.EMPTY),
                Case(
                    "exactly 20000 bytes",
                    bytes = "WEBVTT\n".toByteArray() + ByteArray(20_000 - 7) { 'a'.code.toByte() },
                    expected = null,
                ),
                Case(
                    "20001 bytes",
                    bytes = "WEBVTT\n".toByteArray() + ByteArray(20_001 - 7) { 'a'.code.toByte() },
                    expected = Reason.TOO_LARGE,
                ),
                Case("blank language", lang = " ", bytes = vtt, expected = Reason.INVALID_LANGUAGE),
                Case("malformed language", lang = "english!", bytes = vtt, expected = Reason.INVALID_LANGUAGE),
                Case("underscore language", lang = "en_US", bytes = vtt, expected = Reason.INVALID_LANGUAGE),
                Case(
                    "duplicate language",
                    existing = listOf(VideoCaption("en", "file:///en.vtt")),
                    bytes = vtt,
                    expected = Reason.DUPLICATE_LANGUAGE,
                ),
                Case(
                    "duplicate language case-insensitive",
                    existing = listOf(VideoCaption("EN", "file:///en.vtt")),
                    bytes = vtt,
                    expected = Reason.DUPLICATE_LANGUAGE,
                ),
                Case("21st track", existing = twenty, lang = "de", bytes = vtt, expected = Reason.TOO_MANY),
                Case("20th track", existing = twenty.take(19), lang = "de", bytes = vtt, expected = null),
            )
        cases.forEach { c ->
            val result = VideoCaptionRules.validate(c.existing, c.lang, c.displayName, c.mime, c.bytes)
            val actual = (result as? VideoCaptionRules.Result.Invalid)?.reason
            assertEquals(c.name, c.expected, actual)
        }
    }

    @Test
    fun `valid result trims the language tag`() {
        val result = VideoCaptionRules.validate(emptyList(), "  es ", "a.vtt", null, vtt)
        assertEquals(VideoCaptionRules.Result.Valid("es"), result)
    }

    @Test
    fun `readCapped stops one byte past the caption limit`() {
        val big = ByteArray(50_000) { 1 }
        assertEquals(VideoCaptionRules.MAX_CAPTION_BYTES + 1, VideoCaptionRules.readCapped(ByteArrayInputStream(big)).size)
        assertArrayEquals(vtt, VideoCaptionRules.readCapped(ByteArrayInputStream(vtt)))
    }
}
