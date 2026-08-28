package blue.catbird.services.posting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkCardSuggesterTest {

    private val suggester = LinkCardSuggester()

    @Test
    fun `url suggested only after trailing space`() {
        val past = mutableSetOf<String>()
        val prev = listOf(LinkCardSuggester.DetectedLink("https://google.com", 10, ""))
        val next = listOf(LinkCardSuggester.DetectedLink("https://google.com", 10, " "))

        // Still typing - no whitespace after link
        assertNull(suggester.suggest(false, prev, emptyList(), past))
        // Space added - suggest URL
        assertEquals("https://google.com", suggester.suggest(false, next, prev, past))
        // Already suggested - do not suggest again
        assertNull(suggester.suggest(false, next, next, past))
    }

    @Test
    fun `immediate mode suggests valid url immediately`() {
        val past = mutableSetOf<String>()
        val links = listOf(LinkCardSuggester.DetectedLink("https://example.com/page", 20, ""))

        val suggested = suggester.suggest(true, links, emptyList(), past)
        assertEquals("https://example.com/page", suggested)
        assertTrue(past.contains("https://example.com/page"))

        // Immediate mode on already suggested link returns null
        val nextSuggested = suggester.suggest(true, links, emptyList(), past)
        assertNull(nextSuggested)
    }

    @Test
    fun `deleting url from text re-arms suggestion`() {
        val past = mutableSetOf<String>()
        val link = LinkCardSuggester.DetectedLink("https://example.com", 10, " ")

        suggester.suggest(false, listOf(link), emptyList(), past)
        assertTrue(past.contains("https://example.com"))

        // User deletes the link from text
        suggester.suggest(false, emptyList(), listOf(link), past)
        assertFalse(past.contains("https://example.com"))

        // User re-types link
        val retyped = suggester.suggest(false, listOf(link), emptyList(), past)
        assertEquals("https://example.com", retyped)
    }

    @Test
    fun `isValidUrlAndDomain rejects invalid urls and private ips`() {
        assertTrue(suggester.isValidUrlAndDomain("https://bsky.app"))
        assertTrue(suggester.isValidUrlAndDomain("http://example.com/path?arg=1"))
        assertFalse(suggester.isValidUrlAndDomain("not-a-url"))
        assertFalse(suggester.isValidUrlAndDomain("http://localhost:8080"))
        assertFalse(suggester.isValidUrlAndDomain("http://127.0.0.1/test"))
        assertFalse(suggester.isValidUrlAndDomain("http://192.168.1.1/test"))
    }
}
