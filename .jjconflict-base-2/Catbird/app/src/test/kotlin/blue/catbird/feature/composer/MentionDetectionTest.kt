package blue.catbird.feature.composer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class MentionDetectionTest {

    @Test
    fun `detects mention token at the end`() {
        val token = detectMentionToken("@jo", 3)
        assertNotNull(token)
        assertEquals("jo", token!!.query)
        assertEquals(0, token.startIndex)
        assertEquals(3, token.endIndex)
    }

    @Test
    fun `detects mention token in the middle of a word`() {
        val token = detectMentionToken("hello @alice", 9) // cursor right after 'l' of @alice
        assertNotNull(token)
        assertEquals("al", token!!.query)
        assertEquals(6, token.startIndex)
        assertEquals(9, token.endIndex)
    }

    @Test
    fun `does not detect mention when not preceded by whitespace or start`() {
        val token = detectMentionToken("email a@b.com", 13) // cursor at the end
        assertNull(token)
    }

    @Test
    fun `detects empty token right after @`() {
        val token = detectMentionToken("@", 1) // cursor right after @
        assertNotNull(token)
        assertEquals("", token!!.query)
        assertEquals(0, token.startIndex)
        assertEquals(1, token.endIndex)
    }

    @Test
    fun `returns null when text does not contain at symbol`() {
        val token = detectMentionToken("hello world", 5)
        assertNull(token)
    }
}
