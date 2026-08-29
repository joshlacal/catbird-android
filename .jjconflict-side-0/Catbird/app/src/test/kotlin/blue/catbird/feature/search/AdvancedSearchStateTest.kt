package blue.catbird.feature.search

import blue.catbird.domain.search.SearchFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedSearchStateTest {

    @Test
    fun `parse and serialize round-trip`() {
        val parsed = AdvancedSearchState.parse("from:@alice \"hello world\" -spam #cats", SearchFilters())
        assertEquals("hello world", parsed.exactPhrase)
        assertEquals("spam", parsed.negatedWords)

        val (q, filters) = parsed.serialize()
        assertEquals("\"hello world\" -spam", q)
        assertEquals("alice", filters.author)
        assertEquals("cats", filters.tag)
    }

    @Test
    fun `parse and serialize with structured filters`() {
        val filters = SearchFilters(
            author = "bob",
            media = true,
            following = true,
            since = "2024-01-01",
            until = "2024-02-01",
            lang = "ja",
            replies = "only",
        )
        val parsed = AdvancedSearchState.parse("search term", filters)
        assertEquals("search term", parsed.query)
        assertEquals(MediaFilter.MEDIA, parsed.media)
        assertEquals(FromFilter.FOLLOWING, parsed.from)
        assertEquals(RepliesFilter.ONLY, parsed.replies)
        assertEquals("2024-01-01", parsed.since)
        assertEquals("2024-02-01", parsed.until)
        assertEquals("ja", parsed.language)

        val (q, serializedFilters) = parsed.serialize()
        assertEquals("search term", q)
        assertEquals("bob", serializedFilters.author)
        assertTrue(serializedFilters.media)
        assertTrue(serializedFilters.following)
        assertEquals("only", serializedFilters.replies)
        assertEquals("2024-01-01", serializedFilters.since)
        assertEquals("2024-02-01", serializedFilters.until)
        assertEquals("ja", serializedFilters.lang)
    }
}
