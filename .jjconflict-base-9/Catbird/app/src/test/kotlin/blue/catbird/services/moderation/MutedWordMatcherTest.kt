package blue.catbird.services.moderation

import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class MutedWordMatcherTest {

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
    }
}
