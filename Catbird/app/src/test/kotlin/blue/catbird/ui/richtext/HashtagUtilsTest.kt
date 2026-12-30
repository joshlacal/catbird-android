package blue.catbird.ui.richtext

import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HashtagUtilsTest {
    @Test
    fun displayAndRouteTagsFormatHashtagsAndCashtags() {
        assertEquals("#photography", HashtagUtils.displayTag("photography"))
        assertEquals("#Photography", HashtagUtils.displayTag("#Photography"))
        assertEquals("\$AAPL", HashtagUtils.displayTag("\$aapl"))
        assertEquals("\$NVDA", HashtagUtils.displayTag("  \$nvda  "))
        assertEquals("", HashtagUtils.displayTag("   "))

        assertEquals("photography", HashtagUtils.routeTag("#photography"))
        assertEquals("\$AAPL", HashtagUtils.routeTag("\$aapl"))
    }

    @Test
    fun composerInitialTextIncludesTrailingSpaceForHashtagsAndCashtags() {
        assertEquals("#photography ", HashtagUtils.composerInitialText("photography"))
        assertEquals("\$AAPL ", HashtagUtils.composerInitialText("\$aapl"))
        assertEquals("", HashtagUtils.composerInitialText(""))

        assertEquals(
            "post_composer?initialText=%23photography+",
            Routes.composer(initialText = HashtagUtils.composerInitialText("photography")),
        )
        assertEquals(
            "post_composer?initialText=%24AAPL+",
            Routes.composer(initialText = HashtagUtils.composerInitialText("\$aapl")),
        )
    }

    @Test
    fun hashtagRouteIncludesOptionalAuthorParam() {
        assertEquals("hashtag/photography", Routes.hashtag(HashtagUtils.routeTag("#photography")))
        assertEquals(
            "hashtag/photography?author=alice.bsky.social",
            Routes.hashtag(HashtagUtils.routeTag("#photography"), author = HashtagUtils.normalizeAuthorHandle("@alice.bsky.social")),
        )
        assertEquals(
            "hashtag/%24AAPL?author=alice.bsky.social",
            Routes.hashtag(HashtagUtils.routeTag("\$aapl"), author = "alice.bsky.social"),
        )
    }

    @Test
    fun muteMatchingIsCaseInsensitiveAndRequiresTagTarget() {
        val contentOnly = MutedWord("1", "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)
        val tagOnly = MutedWord("2", "#Spoilers", setOf(MutedWordTarget.TAG), "all", null)
        val both = MutedWord("3", "SPOILERS", setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG), "exclude-following", null)
        val other = MutedWord("4", "cats", setOf(MutedWordTarget.TAG), "all", null)

        assertFalse(HashtagUtils.isTagMuted(listOf(contentOnly, other), "spoilers"))
        assertTrue(HashtagUtils.isTagMuted(listOf(contentOnly, tagOnly, both, other), "#spoilers"))
        assertEquals(
            listOf(tagOnly, both),
            HashtagUtils.matchingMutedWords(listOf(contentOnly, tagOnly, both, other), "SpOiLeRs"),
        )
    }

    @Test
    fun newMutedTagWordNormalizesTagAndUsesAllActors() {
        val word = HashtagUtils.newMutedTagWord("#Spoilers")
        assertNull(word.id)
        assertEquals("spoilers", word.value)
        assertEquals(setOf(MutedWordTarget.TAG), word.targets)
        assertEquals("all", word.actorTarget)
        assertNull(word.expiresAt)

        val cashtagWord = HashtagUtils.newMutedTagWord("\$AAPL")
        assertEquals("\$aapl", cashtagWord.value)
        assertEquals(setOf(MutedWordTarget.TAG), cashtagWord.targets)
    }

    @Test
    fun normalizeAuthorHandleStripsAtSignAndBlankValues() {
        assertEquals("alice.bsky.social", HashtagUtils.normalizeAuthorHandle("  @alice.bsky.social "))
        assertEquals("alice.bsky.social", HashtagUtils.normalizeAuthorHandle("alice.bsky.social"))
        assertNull(HashtagUtils.normalizeAuthorHandle(null))
        assertNull(HashtagUtils.normalizeAuthorHandle("   "))
        assertNull(HashtagUtils.normalizeAuthorHandle("@"))
    }
}
