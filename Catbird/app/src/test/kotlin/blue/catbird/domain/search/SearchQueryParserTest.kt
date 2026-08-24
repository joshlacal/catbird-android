package blue.catbird.domain.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryParserTest {

    @Test
    fun `tokenize preserves quoted phrases and parentheses`() {
        val raw = """hello "world test" (a OR b) tag:#cats normal"""
        val tokens = SearchQueryParser.tokenize(raw)
        assertEquals(listOf("hello", "\"world test\"", "(a OR b)", "tag:#cats", "normal"), tokens)
    }

    @Test
    fun `augment normalizes smart quotes`() {
        val raw = "“hello world” and ‘other’ or ”end“"
        val augmented = SearchQueryParser.augment(raw)
        assertEquals("\"hello world\" and ‘other’ or \"end\"", augmented)
    }

    @Test
    fun `extractFromMe handles from me`() {
        val (cleaned, hadFromMe) = SearchQueryParser.extractFromMe("cats from:me dogs")
        assertEquals("cats dogs", cleaned)
        assertTrue(hadFromMe)

        val (cleaned2, hadFromMe2) = SearchQueryParser.extractFromMe("from:me")
        assertEquals("", cleaned2)
        assertTrue(hadFromMe2)

        val (cleaned3, hadFromMe3) = SearchQueryParser.extractFromMe("cats dogs")
        assertEquals("cats dogs", cleaned3)
        assertFalse(hadFromMe3)
    }

    @Test
    fun `appendFromMe appends correctly`() {
        assertEquals("cats from:me", SearchQueryParser.appendFromMe("cats", true))
        assertEquals("from:me", SearchQueryParser.appendFromMe("", true))
        assertEquals("cats from:me", SearchQueryParser.appendFromMe("cats from:me", true))
        assertEquals("cats", SearchQueryParser.appendFromMe("cats", false))
    }

    @Test
    fun `extractParams lifts operators correctly`() {
        val extracted = SearchQueryParser.extractParams(
            "from:@alice.bsky.social mentions:@bob to:@charlie domain:nytimes.com url:https://example.com lang:ja since:2024-01-01 until:2024-02-01 #dogs tag:#cats kittens from:me"
        )
        assertEquals("kittens from:me", extracted.q)
        assertEquals("alice.bsky.social", extracted.author)
        assertEquals("bob", extracted.mentions)
        assertEquals("nytimes.com", extracted.domain)
        assertEquals("https://example.com", extracted.url)
        assertEquals("ja", extracted.lang)
        assertEquals("2024-01-01", extracted.since)
        assertEquals("2024-02-01", extracted.until)
        assertEquals(listOf("dogs", "cats"), extracted.tags)
    }

    @Test
    fun `extractParams leaves invalid dates in query`() {
        val extracted = SearchQueryParser.extractParams("since:not-a-date until:2024-99-99 cats")
        assertEquals("since:not-a-date until:2024-99-99 cats", extracted.q)
        assertNull(extracted.since)
        assertNull(extracted.until)
    }

    @Test
    fun `buildV2Parameters lifts operators and merges with structured filters`() {
        val params = SearchQueryParser.buildV2Parameters(
            query = "from:@alice.test cats #dogs since:2024-01-01",
            filters = SearchFilters(tag = "cats", media = true),
            sort = "top",
            cursor = null,
        )
        assertEquals("cats", params.query)
        assertEquals(listOf("alice.test"), params.authors?.map { it.toString() })
        assertEquals(listOf("dogs", "cats"), params.hashtags)
        assertEquals("2024-01-01T00:00:00Z", params.since)
        assertEquals(true, params.hasMedia)
        assertEquals(true, params.allTime)
        assertEquals("top", params.sort)
    }

    @Test
    fun `buildV2Parameters maps latest sort to recent`() {
        val params = SearchQueryParser.buildV2Parameters(
            query = "test",
            filters = SearchFilters(),
            sort = "latest",
            cursor = "cursor123",
        )
        assertEquals("recent", params.sort)
        assertEquals("cursor123", params.cursor)
    }

    @Test
    fun `serialize and parse history entry`() {
        val filters = SearchFilters(author = "alice", media = true)
        val serialized = SearchQueryParser.serializeHistoryEntry("cats", filters)
        assertTrue(serialized.contains("cats"))
        assertTrue(serialized.contains("alice"))

        val (parsedQ, parsedFilters) = SearchQueryParser.parseHistoryEntry(serialized)
        assertEquals("cats", parsedQ)
        assertEquals("alice", parsedFilters.author)
        assertTrue(parsedFilters.media)

        val plainSerialized = SearchQueryParser.serializeHistoryEntry("simple", SearchFilters())
        assertEquals("simple", plainSerialized)
        val (plainQ, plainFilters) = SearchQueryParser.parseHistoryEntry(plainSerialized)
        assertEquals("simple", plainQ)
        assertTrue(plainFilters.isEmpty())
    }
}
