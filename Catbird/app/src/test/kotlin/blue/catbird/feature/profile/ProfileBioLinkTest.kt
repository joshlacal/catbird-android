package blue.catbird.feature.profile

import blue.catbird.ui.components.HighlightKind
import blue.catbird.ui.components.findHighlightTokens
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileBioLinkTest {

    private fun targets(bio: String) = findHighlightTokens(bio).map(::bioLinkTarget)

    @Test
    fun bioTokensMapToUrlMentionAndHashtagTargets() {
        val bio = "Writer. Site: https://example.com/blog, also catbird.blue! Ping @alice.bsky.social about #Kotlin."
        assertEquals(
            listOf(
                BioLinkTarget.Url("https://example.com/blog", "https://example.com/blog"),
                BioLinkTarget.Url("https://catbird.blue", "catbird.blue"),
                BioLinkTarget.Mention("alice.bsky.social"),
                BioLinkTarget.Hashtag("Kotlin"),
            ),
            targets(bio),
        )
    }

    @Test
    fun tokenRangesExcludeTrailingPunctuation() {
        val bio = "see (https://en.wikipedia.org/wiki/Foo_(bar))."
        val token = findHighlightTokens(bio).single()
        assertEquals(HighlightKind.URL, token.kind)
        assertEquals("https://en.wikipedia.org/wiki/Foo_(bar)", bio.substring(token.start, token.end))
    }

    @Test
    fun nonLinksAreNotTappable() {
        assertEquals(emptyList<BioLinkTarget>(), targets("e.g. version 1.2.3 and #2024 and @ alone"))
    }

    @Test
    fun httpSchemeIsKeptAsIs() {
        assertEquals(
            listOf(BioLinkTarget.Url("http://old.example.org", "http://old.example.org")),
            targets("http://old.example.org"),
        )
    }
}
