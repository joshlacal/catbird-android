package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import blue.catbird.domain.model.FacetFeature
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.QuotePost
import blue.catbird.domain.model.RichTextFacet
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextLinkHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CompactFeedTest {
    @get:Rule val ui = createComposeRule()
    private val caption = "Sketching the seed heads that stayed standing through the first frost. #birds"
    private val quote =
        QuotePost(
            uri = "at://did:plc:river/app.bsky.feed.post/one",
            cid = "",
            author = FeedAuthor("did:plc:river", "river.test", "River", null),
            text = "Look who stopped by.",
            indexedAt = "2026-12-08T12:30:00Z",
            embed = null,
        )
    private val post =
        PostCardData(
            authorName = "River",
            authorHandle = "river.example",
            authorAvatarUrl = null,
            authorDid = "did:plc:other",
            text = caption,
            facets = listOf(RichTextFacet(caption.indexOf('#'), caption.length, FacetFeature.Hashtag("birds"))),
            embed = FeedEmbed.Record(quote),
            formattedTimeAgo = "4w",
        )
    private var selected: RichLinkTarget? = null
    private var opened = ""
    private var outerClicks = 0

    @Test
    fun captionAndQuotedIdentity() = checkPost(LayoutDirection.Ltr)

    @Test
    fun mirroredCaptionAndQuotedIdentity() = checkPost(LayoutDirection.Rtl)

    private fun checkPost(direction: LayoutDirection) {
        ui.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalRichTextLinkHandler provides RichTextLinkHandler { selected = it },
            ) {
                CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                    Surface {
                        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            PostCard(
                                post = post,
                                onPostClick = { outerClicks++ },
                                onQuotePostClick = { opened = it },
                                onBookmarkClick = {},
                            )
                        }
                    }
                }
            }
        }
        val body = ui.onNodeWithText(caption, useUnmergedTree = true)
        val handle = ui.onNodeWithText("@river.test", substring = true, useUnmergedTree = true)
        captureExpressiveScreen("post-$direction", ui.onRoot())
        val card = ui.onNodeWithTag("post_card")
        val cardWidth = card.getUnclippedBoundsInRoot().width
        val large =
            card
                .fetchSemanticsNode()
                .layoutInfo.density.fontScale >= 1.8f
        val expectedInset = if (cardWidth <= 420.dp && large) 32f else 92f
        if (cardWidth in 319.dp..420.dp && (large || cardWidth >= 400.dp)) {
            assertEquals(cardWidth.value - expectedInset, body.getUnclippedBoundsInRoot().width.value, 1f)
        }
        assertReadable(handle)
        assertReadable(ui.onNodeWithText("@river.example", useUnmergedTree = true))
        assertTrue(card.fetchSemanticsNode().config[SemanticsActions.CustomActions].isNotEmpty())
        assertTrue(card.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].any { it.contains(caption) })
        body.performFirstLinkClick()
        ui
            .onNodeWithText(quote.text, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .performTouchInput { click() }
        ui.onNodeWithContentDescription("Share").performScrollTo().assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(RichLinkTarget.Hashtag("birds", authorHandle = post.authorHandle), selected)
            assertEquals(quote.uri, opened)
            assertEquals(0, outerClicks)
        }
    }

    private fun assertReadable(node: SemanticsNodeInteraction) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        assertEquals(ResolvedTextDirection.Ltr, text.getParagraphDirection(0))
        assertTrue(text.getBoundingBox(0).left < text.getBoundingBox(1).left)
        // Paragraph extents can exceed integer pixel bounds by a fraction of a pixel.
        val last = text.lineCount - 1
        assertEquals(text.layoutInput.text.length, text.getLineEnd(last, visibleEnd = true))
        assertTrue(text.getLineBottom(last) <= text.size.height + 1f)
        for (line in 0..last) {
            assertFalse(text.isLineEllipsized(line))
            assertTrue(text.getLineLeft(line) >= -1f)
            assertTrue(text.getLineRight(line) <= text.size.width + 1f)
        }
        node.assertIsDisplayed()
    }
}
