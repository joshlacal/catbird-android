package blue.catbird

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.search.TabPage
import blue.catbird.feature.search.tag.TagFeedResults
import blue.catbird.feature.search.tag.TagFeedUiState
import blue.catbird.feature.search.tag.TagSort
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TagFeedTabsTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun regularTabs() = switchTabs(LayoutDirection.Ltr, 1f)

    @Test
    fun largeTextTabs() = switchTabs(LayoutDirection.Ltr, 2f)

    @Test
    fun largeTextTabsRtl() = switchTabs(LayoutDirection.Rtl, 2f)

    private fun switchTabs(
        direction: LayoutDirection,
        scale: Float,
    ) {
        var state by mutableStateOf(TagFeedUiState(title = "#birds", top = posts("Robin"), latest = posts("Lark")))
        val selections = mutableListOf<TagSort>()
        val shot = "tabs-$direction-${scale.toInt()}"
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(modifier = Modifier.width(320.dp).testTag("tag-feed")) {
                        TagFeedResults(
                            uiState = state,
                            onSelectSort = {
                                selections += it
                                state = state.copy(sort = it)
                            },
                            onPostClick = {},
                            onAuthorClick = {},
                            onHashtagClick = {},
                            onLoadMore = {},
                            onRefresh = {},
                        )
                    }
                }
            }
        }
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        val top = ui.onNode(tab and hasText("Top"))
        val latest = ui.onNode(tab and hasText("Latest"))
        top
            .assertIsSelected()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        latest
            .assertIsNotSelected()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        assertTabGap(top, latest)
        val results = ui.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        results.performScrollToIndex(8)
        ui.onNodeWithText("Robin 8", useUnmergedTree = true).assertIsDisplayed()
        latest.performTouchInput { click() }
        latest.assertIsSelected()
        top.assertIsNotSelected()
        assertTabGap(top, latest)
        ui.onNodeWithText("Lark 0", useUnmergedTree = true).assertIsDisplayed()
        captureExpressiveScreen("$shot-latest", ui.onNodeWithTag("tag-feed"))
        results.performScrollToIndex(4)
        top.performClick()
        top.assertIsSelected()
        latest.assertIsNotSelected()
        ui.onNodeWithText("Robin 8", useUnmergedTree = true).assertIsDisplayed()
        captureExpressiveScreen("$shot-restored", ui.onNodeWithTag("tag-feed"))
        latest.performClick()
        ui.onNodeWithText("Lark 4", useUnmergedTree = true).assertIsDisplayed()
        ui.runOnIdle { assertEquals(listOf(TagSort.LATEST, TagSort.TOP, TagSort.LATEST), selections) }
    }

    private fun assertTabGap(
        top: SemanticsNodeInteraction,
        latest: SemanticsNodeInteraction,
    ) {
        val a = top.fetchSemanticsNode().touchBoundsInRoot
        val b = latest.fetchSemanticsNode().touchBoundsInRoot
        val gap = maxOf(a.left, b.left) - minOf(a.right, b.right)
        assertTrue("Tab hit regions too close: $a and $b", gap >= with(ui.density) { 8.dp.roundToPx() })
    }

    private fun posts(bird: String) =
        TabPage(
            items =
                List(16) { index ->
                    FeedPost(
                        uri = "at://did:example:river/app.bsky.feed.post/$bird$index",
                        cid = "$bird$index",
                        author = FeedAuthor("did:example:river", "river.test", "River", null),
                        text = "$bird $index",
                        indexedAt = "2026-11-24T12:00:00Z",
                        replyCount = 0,
                        repostCount = 0,
                        likeCount = 0,
                        quoteCount = 0,
                        isLiked = false,
                        isReposted = false,
                        isBookmarked = false,
                        likeUri = null,
                        repostUri = null,
                        embed = null,
                        reason = null,
                        reply = null,
                    )
                },
            isFetched = true,
        )
}
