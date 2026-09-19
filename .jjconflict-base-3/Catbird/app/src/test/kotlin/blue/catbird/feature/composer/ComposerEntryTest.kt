package blue.catbird.feature.composer

import blue.catbird.services.posting.FacetDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerEntryTest {

    @Test
    fun `toShortUrl trims protocol and truncates long URLs`() {
        val shortUrl = "https://example.com/a"
        assertEquals("example.com/a", FacetDetector.toShortUrl(shortUrl))

        val longUrl = "https://example.com/very/long/path/segments/here/that/exceed/27/chars"
        val shortened = FacetDetector.toShortUrl(longUrl)
        assertEquals("example.com/very/long/path/…", shortened)
        assertEquals(28, shortened.length) // 27 chars + 1 ellipsis
    }

    @Test
    fun `shortenLinks replaces URLs with shortened versions`() {
        val text = "Check this out https://example.com/very/long/path/segments/here and enjoy"
        val shortened = FacetDetector.shortenLinks(text)
        assertTrue(shortened.contains("example.com/very/long/path/…"))
        assertTrue(shortened.startsWith("Check this out "))
        assertTrue(shortened.endsWith(" and enjoy"))
    }

    @Test
    fun `shortenedGraphemeLength counts shortened length not full raw URL`() {
        val rawText = "Look https://example.com/very/long/path/segments/here/that/is/very/long"
        val rawLength = rawText.length
        val shortenedCount = FacetDetector.shortenedGraphemeLength(rawText)

        // "Look " (5) + "example.com/very/long/path/…" (28) = 33
        assertEquals(33, shortenedCount)
        assertTrue(shortenedCount < rawLength)
    }
}
