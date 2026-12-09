package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class MutedWordMatcherTest {

    @Before
    fun resetCache() {
        MutedWordMatcher.clearPatternCache()
    }

    @Test
    fun word_boundary_matching_works() {
        val mutedWords = listOf(
            MutedWord(
                id = "1",
                value = "cat",
                targets = setOf(MutedWordTarget.CONTENT),
                actorTarget = null,
                expiresAt = null
            )
        )

        val match1 = MutedWordMatcher.match(
            postText = "I love my cat very much",
            tags = emptyList(),
            altTexts = emptyList(),
            authorDid = "did:plc:someone",
            isFollowingAuthor = false,
            mutedWords = mutedWords
        )
        assertNotNull("Should match exact word 'cat'", match1)

        val match2 = MutedWordMatcher.match(
            postText = "This is a catalog of items",
            tags = emptyList(),
            altTexts = emptyList(),
            authorDid = "did:plc:someone",
            isFollowingAuthor = false,
            mutedWords = mutedWords
        )
        assertNull("Should not match substring in 'catalog'", match2)
    }

    @Test
    fun tag_matching_works() {
        val mutedWords = listOf(
            MutedWord(
                id = "2",
                value = "crypto",
                targets = setOf(MutedWordTarget.TAG),
                actorTarget = null,
                expiresAt = null
            )
        )

        val matchTag = MutedWordMatcher.match(
            postText = "Investing update",
            tags = listOf("crypto", "stocks"),
            altTexts = emptyList(),
            authorDid = "did:plc:someone",
            isFollowingAuthor = false,
            mutedWords = mutedWords
        )
        assertNotNull("Should match tag 'crypto'", matchTag)

        val matchHashTag = MutedWordMatcher.match(
            postText = "Investing update",
            tags = listOf("#CRYPTO"),
            altTexts = emptyList(),
            authorDid = "did:plc:someone",
            isFollowingAuthor = false,
            mutedWords = mutedWords
        )
        assertNotNull("Should match prefixed tag '#CRYPTO'", matchHashTag)
    }

    @Test
    fun pattern_cache_reuses_compiled_pattern_and_respects_bound() {
        val p1 = MutedWordMatcher.compiledPatternFor("spoiler")
        val p2 = MutedWordMatcher.compiledPatternFor("spoiler")
        assertSame("Repeated lookups should reuse the exact compiled Pattern", p1, p2)

        val mutedWords = listOf(
            MutedWord(
                id = "mw-1",
                value = "  spoiler  ",
                targets = setOf(MutedWordTarget.CONTENT),
                actorTarget = null,
                expiresAt = null,
            )
        )
        assertNotNull(
            MutedWordMatcher.match(
                postText = "Huge SPOILER alert",
                tags = emptyList(),
                altTexts = emptyList(),
                authorDid = "did:plc:a",
                isFollowingAuthor = false,
                mutedWords = mutedWords,
            )
        )
        assertEquals("Trimmed word should hit the same cache entry", 1, MutedWordMatcher.patternCacheSize())

        // Exceed cache capacity and verify strict LRU bound
        for (i in 0 until MutedWordMatcher.MAX_PATTERN_CACHE_SIZE + 50) {
            MutedWordMatcher.compiledPatternFor("word_$i")
        }
        assertTrue(
            "Cache size must stay <= ${MutedWordMatcher.MAX_PATTERN_CACHE_SIZE}",
            MutedWordMatcher.patternCacheSize() <= MutedWordMatcher.MAX_PATTERN_CACHE_SIZE,
        )
    }

    @Test
    fun expiration_and_exclude_following_and_alt_text_preserved() {
        val now = Instant.parse("2026-08-24T12:00:00Z")
        val expiredWord = MutedWord(
            id = "expired",
            value = "oldnews",
            targets = setOf(MutedWordTarget.CONTENT),
            actorTarget = null,
            expiresAt = now.minusSeconds(60),
        )
        val nonFollowingWord = MutedWord(
            id = "non-following",
            value = "spoilers",
            targets = setOf(MutedWordTarget.CONTENT),
            actorTarget = "exclude-following",
            expiresAt = now.plusSeconds(3600),
        )

        assertNull(
            MutedWordMatcher.match(
                postText = "Breaking oldnews here",
                tags = emptyList(),
                altTexts = emptyList(),
                authorDid = "did:plc:a",
                isFollowingAuthor = false,
                mutedWords = listOf(expiredWord),
                now = now,
            )
        )
        assertNull(
            MutedWordMatcher.match(
                postText = "Here are spoilers",
                tags = emptyList(),
                altTexts = emptyList(),
                authorDid = "did:plc:friend",
                isFollowingAuthor = true,
                mutedWords = listOf(nonFollowingWord),
                now = now,
            )
        )
        assertNotNull(
            MutedWordMatcher.match(
                postText = "Check out this photo",
                tags = emptyList(),
                altTexts = listOf("Image contains spoilers from finale"),
                authorDid = "did:plc:stranger",
                isFollowingAuthor = false,
                mutedWords = listOf(nonFollowingWord),
                now = now,
            )
        )
    }

    @Test
    fun pattern_cache_is_thread_safe_under_concurrent_access() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (0 until 32).map { idx ->
                Callable {
                    val key = "concurrent_${idx % 4}"
                    MutedWordMatcher.compiledPatternFor(key)
                }
            }
            val patterns = pool.invokeAll(tasks).map { it.get() }
            for (bucket in 0 until 4) {
                val expected = MutedWordMatcher.compiledPatternFor("concurrent_$bucket")
                val bucketPatterns = patterns.filterIndexed { index, _ -> index % 4 == bucket }
                assertTrue(bucketPatterns.all { it === expected })
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
