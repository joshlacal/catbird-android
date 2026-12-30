package blue.catbird.data.prefs

import blue.catbird.data.prefs.model.MutedWordTarget
import blue.catbird.data.prefs.model.PreferencesMapper
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.petrel.generated.AppBskyActorDefsAdultContentPref
import blue.catbird.petrel.generated.AppBskyActorDefsInterestsPref
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWord
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWordTarget
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWordsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeed
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeedsPrefV2
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencesMapperTest {
    @Test
    fun unknown_preference_types_survive_a_round_trip() {
        val unknown =
            AppBskyActorDefsPreferencesPreferencesUnion.Unexpected(
                buildJsonObject { put("customKey", "customValue") },
            )
        val raw =
            listOf(
                AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref(
                    AppBskyActorDefsAdultContentPref(enabled = true),
                ),
                unknown,
            )

        val domain = PreferencesMapper.fromUnion(raw)
        assertTrue(domain.moderationPrefs.adultContentEnabled)
        assertEquals(1, domain.passthrough.size)
        assertEquals(unknown, domain.passthrough[0])

        val backToRaw = PreferencesMapper.toUnion(domain)
        val hasUnknown = backToRaw.any { it is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected }
        assertTrue("Unknown preference should be preserved in toUnion", hasUnknown)
    }

    @Test
    fun muted_words_sanitize_hashtag_and_add_tag_target() {
        val raw =
            listOf(
                AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref(
                    AppBskyActorDefsMutedWordsPref(
                        items =
                            listOf(
                                AppBskyActorDefsMutedWord(
                                    id = "1",
                                    value = "#crypto",
                                    targets =
                                        listOf(
                                            AppBskyActorDefsMutedWordTarget.CONTENT,
                                            AppBskyActorDefsMutedWordTarget.fromValue("future-target"),
                                        ),
                                    actorTarget = null,
                                    expiresAt = null,
                                ),
                            ),
                    ),
                ),
            )

        val domain = PreferencesMapper.fromUnion(raw)
        assertEquals(1, domain.moderationPrefs.mutedWords.size)
        val mw = domain.moderationPrefs.mutedWords[0]
        assertEquals("crypto", mw.value)
        assertTrue(mw.targets.contains(MutedWordTarget.TAG))
        assertTrue(mw.targets.contains(MutedWordTarget.CONTENT))
        val encoded =
            PreferencesMapper
                .toUnion(domain)
                .filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref>()
                .single()
        assertTrue(
            encoded.value.items
                .single()
                .targets
                .any { it.value == "future-target" },
        )
    }

    @Test
    fun saved_feeds_v2_unknown_types_filtered_from_domain() {
        val raw =
            listOf(
                AppBskyActorDefsPreferencesPreferencesUnion.SavedFeedsPrefV2(
                    AppBskyActorDefsSavedFeedsPrefV2(
                        items =
                            listOf(
                                AppBskyActorDefsSavedFeed(
                                    id = "feed1",
                                    type = "feed",
                                    value = "at://did:plc:123/app.bsky.feed.generator/test",
                                    pinned = true,
                                ),
                                AppBskyActorDefsSavedFeed(
                                    id = "unknown1",
                                    type = "future_type_xyz",
                                    value = "something",
                                    pinned = false,
                                ),
                            ),
                    ),
                ),
            )

        val domain = PreferencesMapper.fromUnion(raw)
        assertEquals(1, domain.savedFeeds.size)
        assertEquals("feed1", domain.savedFeeds[0].id)
        assertEquals(SavedFeedType.FEED, domain.savedFeeds[0].type)
    }

    @Test
    fun interests_non_empty_round_trip_preserves_tags() {
        val raw =
            listOf(
                AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                    AppBskyActorDefsInterestsPref(tags = listOf("tech", "science", "travel")),
                ),
            )

        val domain = PreferencesMapper.fromUnion(raw)
        assertEquals(listOf("tech", "science", "travel"), domain.interests)

        val encoded = PreferencesMapper.toUnion(domain)
        val interestsPref = encoded.filterIsInstance<AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref>().single()
        assertEquals(listOf("tech", "science", "travel"), interestsPref.value.tags)

        val decodedAgain = PreferencesMapper.fromUnion(encoded)
        assertEquals(listOf("tech", "science", "travel"), decodedAgain.interests)
    }

    @Test
    fun interests_empty_list_omits_interests_pref_and_decodes_empty() {
        val domain = PreferencesMapper.LOGGED_OUT_DEFAULTS.copy(interests = emptyList())

        val encoded = PreferencesMapper.toUnion(domain)
        val hasInterestsPref = encoded.any { it is AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref }
        assertFalse("Empty interests should omit InterestsPref from putPreferences union", hasInterestsPref)

        val decoded = PreferencesMapper.fromUnion(encoded)
        assertTrue(decoded.interests.isEmpty())
    }
}
