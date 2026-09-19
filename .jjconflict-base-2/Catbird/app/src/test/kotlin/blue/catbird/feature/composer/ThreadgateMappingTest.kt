package blue.catbird.feature.composer

import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion
import blue.catbird.petrel.generated.AppBskyFeedPostgateDisableRule
import blue.catbird.petrel.generated.AppBskyFeedThreadgateAllowUnion
import blue.catbird.petrel.generated.AppBskyFeedThreadgateListRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadgateMappingTest {

    @Test
    fun `everybody maps to null allow union`() {
        val settings = listOf(ThreadgateSetting.Everybody)
        assertNull(settings.toAllowUnion())
        assertNull(settings.toActorDefsAllowUnion())
    }

    @Test
    fun `nobody maps to empty allow list`() {
        val settings = listOf(ThreadgateSetting.Nobody)
        assertEquals(emptyList<AppBskyFeedThreadgateAllowUnion>(), settings.toAllowUnion())
        assertEquals(emptyList<AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion>(), settings.toActorDefsAllowUnion())
    }

    @Test
    fun `mention and list rule map correctly`() {
        val listUri = "at://did:plc:test/app.bsky.graph.list/3abc"
        val settings = listOf(ThreadgateSetting.Mention, ThreadgateSetting.ListRule(listUri))

        val allowUnion = settings.toAllowUnion()!!
        assertEquals(2, allowUnion.size)
        assertTrue(allowUnion[0] is AppBskyFeedThreadgateAllowUnion.MentionRule)
        assertTrue(allowUnion[1] is AppBskyFeedThreadgateAllowUnion.ListRule)
        assertEquals(listUri, (allowUnion[1] as AppBskyFeedThreadgateAllowUnion.ListRule).value.list.toString())
    }

    @Test
    fun `threadgateSettingsFromPref round trips correctly`() {
        val listUri = "at://did:plc:test/app.bsky.graph.list/3xyz"
        val pref = AppBskyActorDefsPostInteractionSettingsPref(
            threadgateAllowRules = listOf(
                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.FollowerRule(
                    blue.catbird.petrel.generated.AppBskyFeedThreadgateFollowerRule()
                ),
                AppBskyActorDefsPostInteractionSettingsPrefThreadgateAllowRulesUnion.ListRule(
                    AppBskyFeedThreadgateListRule(list = ATProtocolURI(listUri))
                ),
            ),
            postgateEmbeddingRules = listOf(
                AppBskyActorDefsPostInteractionSettingsPrefPostgateEmbeddingRulesUnion.DisableRule(
                    AppBskyFeedPostgateDisableRule()
                )
            )
        )

        val (settings, quotesDisabled) = threadgateSettingsFromPref(pref)
        assertTrue(quotesDisabled)
        assertEquals(2, settings.size)
        assertEquals(ThreadgateSetting.Followers, settings[0])
        assertEquals(ThreadgateSetting.ListRule(listUri), settings[1])
    }

    @Test
    fun `null pref defaults to Everybody and quotes allowed`() {
        val (settings, quotesDisabled) = threadgateSettingsFromPref(null)
        assertFalse(quotesDisabled)
        assertEquals(listOf(ThreadgateSetting.Everybody), settings)
    }
}
