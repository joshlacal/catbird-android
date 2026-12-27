package blue.catbird.ui

import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.services.moderation.ModerationUi
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.components.buildPostA11yDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostCardAccessibilityStickerTest {
    @Test
    fun stickerSummaryIncludesOnlyTheAuthoredCaption() {
        val alias = ":bird:"
        val post =
            PostCardData(
                authorName = "River",
                authorHandle = "river.test",
                authorAvatarUrl = null,
                authorDid = "did:plc:river",
                text = alias,
                embed = FeedEmbed.Sticker(alias, null),
            )
        val blur = ModerationUi(false, true, false, false, false, null)
        val link = RichTextFacet(0, alias.length, FacetFeature.Link("https://example.org/bird"))

        fun summary(card: PostCardData) = buildPostA11yDescription(card, "now", false)
        for (decision in listOf(null, blur, blur.copy(noOverride = true), blur.copy(filter = true))) {
            val card = post.copy(moderationMediaUi = decision)
            assertEquals(summary(card.copy(text = "", embed = null)), summary(card))
            assertEquals(summary(card.copy(embed = null)), summary(card.copy(facets = listOf(link))))
            assertTrue(summary(card.copy(text = "Hello $alias")).contains("Hello $alias."))
            assertEquals(summary(card.copy(text = "Hello", embed = null)), summary(card.copy(text = "Hello")))
        }
    }
}
