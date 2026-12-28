package blue.catbird.feature.thread

import android.app.Application
import android.os.Build
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SnapSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import blue.catbird.domain.model.ThreadItemV2
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.services.translation.TranslationService
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.PostSpacing
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = Application::class)
class ThreadRailAndRootStatsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun testPost(
        key: String,
        name: String,
        text: String,
        repostCount: Long? = null,
        quoteCount: Long? = null,
        likeCount: Long? = null,
    ): AppBskyFeedDefsPostView {
        val did = "did:plc:ewvi7nxzyoun6zhxrhs64oiz"
        val date = "2026-12-08T12:30:00Z"
        return AppBskyFeedDefsPostView(
            uri = ATProtocolURI("at://$did/app.bsky.feed.post/$key"),
            cid = CID("bafyreig6tezt4cjl2od6b7l3bntyydf3amyjvkqkgzjv5bgwpj7i5uy7mi"),
            author =
                AppBskyActorDefsProfileViewBasic(
                    did = DID.parse(did),
                    handle = Handle("$key.example"),
                    displayName = name,
                ),
            indexedAt = ATProtocolDate(date),
            repostCount = repostCount,
            quoteCount = quoteCount,
            likeCount = likeCount,
            record =
                buildJsonObject {
                    put("text", text)
                    put("createdAt", date)
                },
        )
    }

    @Test
    fun `root post groups two engagement stats at start edge with 8dp gap`() {
        val root = testPost("root", "Maya Lin", "Continuous reading surface.", repostCount = 14, likeCount = 82)
        val translation = TranslationService(ApplicationProvider.getApplicationContext())
        var repostsClicked = false
        var likesClicked = false

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                Box(Modifier.width(390.dp)) {
                    ThreadPostItem(
                        item = ThreadDisplayItem.Post(root.uri.value, ThreadItemV2(root.uri.value, 0, root), true, 0, false),
                        viewMode = ThreadViewOption.TREE,
                        translationService = translation,
                        onRetryTranslate = {},
                        onPostClick = {},
                        onToggleCollapse = {},
                        onAuthorClick = {},
                        onReplyClick = {},
                        onLikeClick = {},
                        onRepostClick = {},
                        onQuoteClick = {},
                        onBookmarkClick = {},
                        onShareClick = {},
                        onOverflowClick = {},
                        onLikedByClick = { likesClicked = true },
                        onRepostedByClick = { repostsClicked = true },
                        onQuotesClick = {},
                        rootControls = {},
                    )
                }
            }
        }

        val rowBounds =
            composeTestRule
                .onNodeWithTag("root_engagement_stats_row", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
        val repostsBounds = composeTestRule.onNodeWithTag("engagement_stat_Reposts").getUnclippedBoundsInRoot()
        val likesBounds = composeTestRule.onNodeWithTag("engagement_stat_Likes").getUnclippedBoundsInRoot()

        assertTrue("Stats should stay grouped near the start edge", likesBounds.right < rowBounds.right - 100.dp)
        val gap = likesBounds.left - repostsBounds.right
        assertTrue("Gap between stats should be 8dp (was $gap)", gap in 7.5.dp..8.5.dp)

        composeTestRule.onNodeWithTag("engagement_stat_Reposts").performClick()
        composeTestRule.onNodeWithTag("engagement_stat_Likes").performClick()
        assertTrue(repostsClicked)
        assertTrue(likesClicked)
    }

    @Test
    fun `root post engagement stats wrap without overlap at 200 percent font scale`() {
        val root = testPost("root2", "Maya Lin", "Large text check.", repostCount = 14, quoteCount = 5, likeCount = 82)
        val translation = TranslationService(ApplicationProvider.getApplicationContext())

        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(Modifier.width(320.dp)) {
                        ThreadPostItem(
                            item = ThreadDisplayItem.Post(root.uri.value, ThreadItemV2(root.uri.value, 0, root), true, 0, false),
                            viewMode = ThreadViewOption.TREE,
                            translationService = translation,
                            onRetryTranslate = {},
                            onPostClick = {},
                            onToggleCollapse = {},
                            onAuthorClick = {},
                            onReplyClick = {},
                            onLikeClick = {},
                            onRepostClick = {},
                            onQuoteClick = {},
                            onBookmarkClick = {},
                            onShareClick = {},
                            onOverflowClick = {},
                            onLikedByClick = {},
                            onRepostedByClick = {},
                            onQuotesClick = {},
                            rootControls = {},
                        )
                    }
                }
            }
        }

        val repostsBounds = composeTestRule.onNodeWithText("Reposts", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val likesBounds = composeTestRule.onNodeWithText("Likes", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Reposts and Likes must not overlap at 200% font scale",
            repostsBounds.right <= likesBounds.left || repostsBounds.bottom <= likesBounds.top,
        )
    }

    @androidx.compose.runtime.Composable
    private fun RenderThreadItem(
        item: ThreadDisplayItem.Post,
        translation: TranslationService,
        onToggleCollapse: () -> Unit = {},
        onLikedByClick: () -> Unit = {},
        onRepostedByClick: () -> Unit = {},
    ) {
        ThreadPostItem(
            item = item,
            viewMode = ThreadViewOption.TREE,
            translationService = translation,
            onRetryTranslate = {},
            onPostClick = {},
            onToggleCollapse = onToggleCollapse,
            onAuthorClick = {},
            onReplyClick = {},
            onLikeClick = {},
            onRepostClick = {},
            onQuoteClick = {},
            onBookmarkClick = {},
            onShareClick = {},
            onOverflowClick = {},
            onLikedByClick = onLikedByClick,
            onRepostedByClick = onRepostedByClick,
            onQuotesClick = {},
            rootControls = {},
        )
    }

    @Test
    fun `continuous gutter rail stretches for multi-line replies, triggers haptics, and exposes custom a11y action`() {
        val longBody =
            "The 48dp tap rail beside the hairline feels so much faster than hunting for tiny collapse buttons. " +
                "It stretches dynamically across multi-line replies without stopping at a hardcoded 32dp stub."
        val reply = testPost("reply1", "Jonas Lindqvist", longBody)
        val translation = TranslationService(ApplicationProvider.getApplicationContext())
        var collapsed by mutableStateOf(false)
        val hapticsRecorded = mutableListOf<HapticFeedbackType>()
        val recordingHaptic =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    hapticsRecorded.add(hapticFeedbackType)
                }
            }

        composeTestRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides recordingHaptic) {
                CatbirdTheme(dynamicColor = false) {
                    Box(Modifier.width(360.dp)) {
                        RenderThreadItem(
                            item =
                                ThreadDisplayItem.Post(
                                    key = reply.uri.value,
                                    item = ThreadItemV2(reply.uri.value, 1, reply),
                                    isAnchor = false,
                                    depth = 1,
                                    showChildLine = !collapsed,
                                    hasChildren = true,
                                    isBranchCollapsed = collapsed,
                                ),
                            translation = translation,
                            onToggleCollapse = { collapsed = !collapsed },
                        )
                    }
                }
            }
        }

        val railNode = composeTestRule.onNodeWithTag("thread_gutter_rail_${reply.uri.value}")
        val hairlineBounds =
            composeTestRule
                .onNodeWithTag("thread_gutter_hairline_${reply.uri.value}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
        val railBounds = railNode.getUnclippedBoundsInRoot()

        assertTrue("Rail must meet 48dp min width (${railBounds.width})", railBounds.width >= 47.5.dp)
        assertTrue("Rail must meet 48dp min height (${railBounds.height})", railBounds.height >= 47.5.dp)
        assertTrue("Hairline must stretch beyond old 32dp stub (${hairlineBounds.height})", hairlineBounds.height > 40.dp)

        val rowNode =
            composeTestRule
                .onNodeWithContentDescription("Reply by Jonas Lindqvist", substring = true)
                .fetchSemanticsNode()
        val customActions = rowNode.config[SemanticsActions.CustomActions]
        assertTrue("Row custom actions must include Collapse thread replies", customActions.any { it.label == "Collapse thread replies" })

        composeTestRule.onNodeWithContentDescription("Collapse thread replies").performClick()
        assertTrue("Tapping gutter rail should collapse branch", collapsed)
        assertEquals(1, hapticsRecorded.size)

        composeTestRule.onNodeWithContentDescription("Expand thread replies").assertIsDisplayed()
        val collapsedState =
            composeTestRule
                .onNodeWithTag("thread_gutter_rail_${reply.uri.value}")
                .fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription]
        assertEquals("Collapsed", collapsedState)
    }

    @Test
    fun `collapsed branch badge aligns to bounded depth indent and preserves 48dp target`() {
        val badge =
            ThreadDisplayItem.CollapsedBranchBadge(
                key = "collapsed_badge_at://test",
                rootUri = "at://test",
                collapsedCount = 4,
                depth = 10,
            )
        var expanded = false

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                Box(Modifier.width(390.dp)) {
                    CollapsedBranchBadgeRow(
                        badge = badge,
                        onExpandClick = { expanded = true },
                    )
                }
            }
        }

        val pillNode = composeTestRule.onNodeWithTag("collapsed_branch_badge_at://test")
        pillNode.assertIsDisplayed()
        val bounds = pillNode.getUnclippedBoundsInRoot()
        val expectedIndent = 6 * 12 + PostSpacing.TextStart.value
        assertTrue("Pill must align to bounded depth indent", bounds.left.value >= expectedIndent - 1f)
        assertTrue("Pill must preserve 48dp min height (${bounds.height})", bounds.height >= 47.5.dp)

        composeTestRule.onNodeWithText("+ 4 replies collapsed", useUnmergedTree = true).assertIsDisplayed()
        pillNode.performClick()
        assertTrue("Clicking collapsed pill should expand branch", expanded)
    }

    @Test
    fun `reduce motion resolves CatbirdMotion thread item specs to SnapSpec`() {
        var placementNormal: FiniteAnimationSpec<IntOffset>? = null
        var placementReduced: FiniteAnimationSpec<IntOffset>? = null
        var fadeReduced: FiniteAnimationSpec<Float>? = null

        composeTestRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                placementNormal = CatbirdMotion.spatialDefault()
                CompositionLocalProvider(
                    LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
                ) {
                    placementReduced = CatbirdMotion.spatialDefault()
                    fadeReduced = CatbirdMotion.effectsFast()
                }
            }
        }

        assertFalse("Normal motion should not be SnapSpec", placementNormal is SnapSpec)
        assertTrue("Reduced motion placement must be SnapSpec", placementReduced is SnapSpec)
        assertTrue("Reduced motion fade must be SnapSpec", fadeReduced is SnapSpec)
    }
}
