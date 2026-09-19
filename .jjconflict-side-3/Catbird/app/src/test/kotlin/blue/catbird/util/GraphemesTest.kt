package blue.catbird.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphemesTest {

    @Test
    fun `emoji sequence counts as single grapheme`() {
        val emojiFamily = "👩‍👩‍👧‍👧"
        assertEquals(1, Graphemes.count(emojiFamily))
    }

    @Test
    fun `combining characters count as single grapheme`() {
        val accented = "e\u0301" // e + combining acute accent = é
        assertEquals(1, Graphemes.count(accented))
        assertEquals(5, Graphemes.count("héllo"))
    }

    @Test
    fun `ascii text counts characters accurately`() {
        assertEquals(5, Graphemes.count("hello"))
        assertEquals(0, Graphemes.count(""))
    }

    @Test
    fun `display name boundary checks`() {
        val string64 = "a".repeat(64)
        val string65 = "a".repeat(65)

        assertEquals(64, Graphemes.count(string64))
        assertEquals(65, Graphemes.count(string65))

        assertTrue(Graphemes.count(string64) <= 64)
        assertFalse(Graphemes.count(string65) <= 64)
    }

    @Test
    fun `bio boundary checks with emoji`() {
        val emojis256 = "🌟".repeat(256)
        val emojis257 = "🌟".repeat(257)

        assertEquals(256, Graphemes.count(emojis256))
        assertEquals(257, Graphemes.count(emojis257))

        assertTrue(Graphemes.count(emojis256) <= 256)
        assertFalse(Graphemes.count(emojis257) <= 256)
    }
}
