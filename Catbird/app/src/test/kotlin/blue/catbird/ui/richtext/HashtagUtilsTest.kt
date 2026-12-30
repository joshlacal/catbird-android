package blue.catbird.ui.richtext

import blue.catbird.data.prefs.HashtagMuteRules
import blue.catbird.data.prefs.model.MutedWord
import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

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
    fun muteMatchingIsCaseInsensitiveRequiresTagTargetAndExcludesExpiredEntries() {
        val now = Instant.parse("2026-12-30T15:00:00Z")
        val contentOnly = MutedWord("1", "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)
        val tagOnly = MutedWord("2", "#Spoilers", setOf(MutedWordTarget.TAG), "all", now.plusSeconds(3600))
        val both = MutedWord("3", "SPOILERS", setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG), "exclude-following", null)
        val expiredPast = MutedWord("4", "spoilers", setOf(MutedWordTarget.TAG), "all", now.minusSeconds(60))
        val expiredAtBoundary = MutedWord("5", "spoilers", setOf(MutedWordTarget.TAG), "all", now)
        val other = MutedWord("6", "cats", setOf(MutedWordTarget.TAG), "all", null)

        assertFalse(HashtagUtils.isTagMuted(listOf(contentOnly, expiredPast, expiredAtBoundary, other), "spoilers", now))
        assertTrue(HashtagUtils.isTagMuted(listOf(contentOnly, tagOnly, both, expiredPast, other), "#spoilers", now))
        assertEquals(
            listOf(tagOnly, both),
            HashtagUtils.matchingMutedWords(listOf(contentOnly, tagOnly, both, expiredPast, expiredAtBoundary, other), "SpOiLeRs", now),
        )
    }

    @Test
    fun applyTagMuteMutationUnmutePreservesMixedTargetsActorScopeExpiryIdentityAndLegacyRules() {
        val now = Instant.parse("2026-12-30T15:00:00Z")
        val future = now.plusSeconds(86_400)
        val past = now.minusSeconds(60)
        val customTarget = MutedWordTarget.fromWire("custom-target")

        val legacyContentOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)
        val legacyTagOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.TAG), "exclude-following", null)
        val mixedRule = MutedWord("id-mixed", "spoilers", setOf(MutedWordTarget.CONTENT, MutedWordTarget.TAG), "exclude-following", future)
        val customMixedRule = MutedWord(null, "spoilers", setOf(MutedWordTarget.TAG, customTarget), "all", future)
        val expiredTagRule = MutedWord("id-expired", "spoilers", setOf(MutedWordTarget.TAG), "all", past)
        val unrelatedRule = MutedWord("id-cats", "cats", setOf(MutedWordTarget.TAG), "all", null)

        val result =
            HashtagMuteRules.applyTagMuteMutation(
                mutedWords = listOf(legacyContentOnly, legacyTagOnly, mixedRule, customMixedRule, expiredTagRule, unrelatedRule),
                rawTag = "#Spoilers",
                muted = false,
                now = now,
            )

        assertEquals(
            listOf(
                legacyContentOnly,
                mixedRule.copy(targets = setOf(MutedWordTarget.CONTENT)),
                customMixedRule.copy(targets = setOf(customTarget)),
                expiredTagRule,
                unrelatedRule,
            ),
            result,
        )
        assertFalse(HashtagUtils.isTagMuted(result, "spoilers", now))
    }

    @Test
    fun applyTagMuteMutationMuteAppendsNewRuleWhenOnlyExpiredOrContentRulesExist() {
        val now = Instant.parse("2026-12-30T15:00:00Z")
        val legacyContentOnly = MutedWord(null, "spoilers", setOf(MutedWordTarget.CONTENT), "all", null)
        val expiredTagRule = MutedWord(null, "spoilers", setOf(MutedWordTarget.TAG), "exclude-following", now.minusSeconds(10))

        val result =
            HashtagMuteRules.applyTagMuteMutation(
                mutedWords = listOf(legacyContentOnly, expiredTagRule),
                rawTag = "#Spoilers",
                muted = true,
                now = now,
                nextId = { "tid-new" },
            )

        assertEquals(
            listOf(
                legacyContentOnly,
                expiredTagRule,
                MutedWord("tid-new", "spoilers", setOf(MutedWordTarget.TAG), "all", null),
            ),
            result,
        )
        assertTrue(HashtagUtils.isTagMuted(result, "spoilers", now))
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
