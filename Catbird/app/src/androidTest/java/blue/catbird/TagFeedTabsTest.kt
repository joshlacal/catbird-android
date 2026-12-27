package blue.catbird

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.repository.TopicSearchMode
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedPost
import blue.catbird.feature.search.TabPage
import blue.catbird.feature.search.tag.TagFeedResults
import blue.catbird.feature.search.tag.TagFeedTopBar
import blue.catbird.feature.search.tag.TagFeedUiState
import blue.catbird.feature.search.tag.TagSort
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class TagFeedTabsTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun regularTabs() = switchTabs(LayoutDirection.Ltr, 1f)

    @Test
    fun largeTextTabs() = switchTabs(LayoutDirection.Ltr, 2f)

    @Test
    fun largeTextTabsRtl() = switchTabs(LayoutDirection.Rtl, 2f)

    @Test
    fun keywordMatches() = checkMatches(Locale.ENGLISH, LayoutDirection.Ltr, "Showing keyword matches")

    @Test
    fun keywordMatchesRtl() = checkMatches(Locale.forLanguageTag("es"), LayoutDirection.Rtl, "Mostrando resultados por palabra clave")

    @Test
    fun keywordMatchesJapanese() = checkMatches(Locale.JAPANESE, LayoutDirection.Ltr, "キーワードに一致する投稿を表示しています")

    @Test
    fun authorFilteredTagsSpanish() = checkAuthor(Locale.forLanguageTag("es"), "De @river")

    @Test
    fun authorFilteredTagsJapanese() = checkAuthor(Locale.JAPANESE, "@river の投稿")

    private fun checkAuthor(
        locale: Locale,
        author: String,
    ) {
        var state by mutableStateOf(TagFeedUiState(title = "#birds", authorHandle = "river", top = posts("Robin"), latest = posts("Lark")))
        renderFeed(LayoutDirection.Ltr, 2f, { state }, { state = state.copy(sort = it) }, locale = locale)
        ui.onNodeWithText(author).assertIsDisplayed()
        val (top, latest) = localizedTabs(locale)
        latest.performTouchInput { click() }
        latest.assertIsSelected()
        top.assertIsNotSelected()
        assertTabGap(top, latest)
        captureExpressiveScreen("tags-${locale.language}", ui.onNodeWithTag("tag-feed"))
    }

    private fun localizedTabs(locale: Locale): Pair<SemanticsNodeInteraction, SemanticsNodeInteraction> {
        val (top, latest, back, copy) =
            when (locale.language) {
                "es" -> listOf("Populares", "Nuevos", "Atrás", "Copiar enlace")
                "ja" -> listOf("人気", "最新", "戻る", "リンクをコピー")
                else -> listOf("Top", "Latest", "Back", "Copy link")
            }
        for (label in listOf(back, copy)) {
            ui
                .onNodeWithContentDescription(label)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        }
        val feed = ui.onNodeWithTag("tag-feed").getUnclippedBoundsInRoot()
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        val nodes =
            listOf(top, latest).map { label ->
                val node = ui.onNode(tab and hasText(label))
                val bounds =
                    node
                        .assertIsDisplayed()
                        .assertHeightIsAtLeast(48.dp)
                        .assertWidthIsAtLeast(48.dp)
                        .getUnclippedBoundsInRoot()
                assertTrue("$label outside $feed at $bounds", bounds.left >= feed.left && bounds.right <= feed.right)
                node
            }
        assertTabGap(nodes.first(), nodes.last())
        return nodes.first().assertIsSelected() to nodes.last().assertIsNotSelected()
    }

    private fun checkMatches(
        locale: Locale,
        direction: LayoutDirection,
        label: String,
    ) {
        var state by mutableStateOf(
            TagFeedUiState(
                title = "birds",
                isHashtag = false,
                top = posts("Robin").copy(cursor = "next", hasMore = true),
                latest = posts("Lark"),
                topicModes = mapOf(TagSort.TOP to TopicSearchMode.DECLARED, TagSort.LATEST to TopicSearchMode.DECLARED),
            ),
        )
        var loads = 0
        renderFeed(direction, 2f, { state }, { state = state.copy(sort = it) }, { loads++ }, locale)
        val (top, latest) = localizedTabs(locale)
        val notice = ui.onNodeWithText(label)
        notice.assertDoesNotExist()
        ui.runOnIdle { state = state.copy(topicModes = state.topicModes + (TagSort.TOP to TopicSearchMode.KEYWORD)) }
        notice.assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val layouts = mutableListOf<TextLayoutResult>()
        notice.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().hasVisualOverflow)
        captureExpressiveScreen("keyword-${locale.language}-$direction", ui.onNodeWithTag("tag-feed"))
        val results = ui.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        results.performScrollToIndex(9)
        ui.onNodeWithText("Robin 8", useUnmergedTree = true).assertIsDisplayed()
        notice.assertDoesNotExist()
        latest.performClick().assertIsSelected()
        top.assertIsNotSelected()
        assertTabGap(top, latest)
        ui.onNodeWithText("Lark 0", useUnmergedTree = true).assertIsDisplayed()
        notice.assertDoesNotExist()
        top.performClick().assertIsSelected()
        latest.assertIsNotSelected()
        ui.onNodeWithText("Robin 8", useUnmergedTree = true).assertIsDisplayed()
        ui.runOnIdle { assertEquals(0, loads) }
        results.performScrollToIndex(16)
        ui.runOnIdle { assertEquals(1, loads) }
        results.performScrollToIndex(0)
        notice.assertIsDisplayed()
        ui.runOnIdle { state = state.copy(topicModes = state.topicModes + (TagSort.TOP to TopicSearchMode.DECLARED)) }
        notice.assertDoesNotExist()
        ui.onNodeWithText("Robin 0", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun renderFeed(
        direction: LayoutDirection,
        scale: Float,
        state: () -> TagFeedUiState,
        onSelect: (TagSort) -> Unit,
        onLoadMore: () -> Unit = {},
        locale: Locale = Locale.ENGLISH,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        val resources = context.createConfigurationContext(config).resources
        ui.setContent {
            CompositionLocalProvider(
                LocalResources provides resources,
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(modifier = Modifier.width(320.dp).testTag("tag-feed")) {
                        Column {
                            if (!state().isHashtag || state().authorHandle != null) {
                                TagFeedTopBar(uiState = state(), onBack = {}, onCopyLink = {})
                            }
                            TagFeedResults(
                                uiState = state(),
                                onSelectSort = onSelect,
                                onPostClick = {},
                                onAuthorClick = {},
                                onHashtagClick = {},
                                onLoadMore = onLoadMore,
                                onRefresh = {},
                            )
                        }
                    }
                }
            }
        }
    }

    private fun switchTabs(
        direction: LayoutDirection,
        scale: Float,
    ) {
        var state by mutableStateOf(TagFeedUiState(title = "#birds", top = posts("Robin"), latest = posts("Lark")))
        val selections = mutableListOf<TagSort>()
        val shot = "tabs-$direction-${scale.toInt()}"
        renderFeed(direction, scale, { state }, {
            selections += it
            state = state.copy(sort = it)
        })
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
