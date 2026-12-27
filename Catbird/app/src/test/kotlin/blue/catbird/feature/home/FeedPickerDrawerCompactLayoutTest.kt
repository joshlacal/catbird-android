package blue.catbird.feature.home

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.data.feed.FeedSourceInfo
import blue.catbird.data.prefs.model.SavedFeed
import blue.catbird.data.prefs.model.SavedFeedType
import blue.catbird.domain.feed.FeedDescriptor
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class FeedPickerDrawerCompactLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private fun sampleFeeds(): List<FeedSourceInfo> =
        listOf(
            FeedSourceInfo(
                savedFeed =
                    SavedFeed(
                        id = "following",
                        type = SavedFeedType.TIMELINE,
                        value = "following",
                        pinned = true,
                    ),
                descriptor = FeedDescriptor.Following,
                uri = "",
                displayName = "Following",
                avatarUrl = null,
                creatorDid = null,
                creatorHandle = null,
                likeCount = null,
                acceptsInteractions = false,
                generatorDid = null,
                contentMode = null,
            ),
            FeedSourceInfo(
                savedFeed =
                    SavedFeed(
                        id = "discover",
                        type = SavedFeedType.FEED,
                        value = "at://did:plc:bsky/app.bsky.feed.generator/whats-hot",
                        pinned = true,
                    ),
                descriptor = FeedDescriptor.Feedgen("at://did:plc:bsky/app.bsky.feed.generator/whats-hot"),
                uri = "at://did:plc:bsky/app.bsky.feed.generator/whats-hot",
                displayName = "Science & Nature",
                avatarUrl = null,
                creatorDid = "did:plc:bsky",
                creatorHandle = "science.bsky.social",
                likeCount = 4200,
                acceptsInteractions = false,
                generatorDid = null,
                contentMode = null,
            ),
        )

    private fun measureTextLayout(text: String): TextLayoutResult {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult action on '$text'", action?.invoke(results) == true)
        assertTrue("Expected at least one TextLayoutResult for '$text'", results.isNotEmpty())
        return results.first()
    }

    private fun collectInteractiveNodes(): List<SemanticsNode> {
        val found = mutableListOf<SemanticsNode>()

        fun visit(node: SemanticsNode) {
            if (SemanticsActions.OnClick in node.config && node.layoutInfo.isPlaced) {
                found += node
            }
            node.children.forEach(::visit)
        }
        visit(compose.onRoot().fetchSemanticsNode())
        return found
    }

    private fun assertAllTargetsAndGapsAccessible(density: Float) {
        val nodes = collectInteractiveNodes()
        assertTrue("Expected interactive drawer controls", nodes.size >= 7)

        for (node in nodes) {
            val hit = node.touchBoundsInRoot
            val widthDp = hit.width / density
            val heightDp = hit.height / density
            val label =
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                    ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                    ?: "id=${node.id}"
            assertTrue("Target '$label' width ${widthDp}dp < 48dp", widthDp >= 47.9f)
            assertTrue("Target '$label' height ${heightDp}dp < 48dp", heightDp >= 47.9f)
        }

        for (i in nodes.indices) {
            for (j in i + 1 until nodes.size) {
                val a = nodes[i]
                val b = nodes[j]
                if (isAncestorOf(a, b) || isAncestorOf(b, a)) continue
                val ra = a.touchBoundsInRoot
                val rb = b.touchBoundsInRoot
                val horizontalGapDp = max(0f, max(ra.left - rb.right, rb.left - ra.right)) / density
                val verticalGapDp = max(0f, max(ra.top - rb.bottom, rb.top - ra.bottom)) / density
                val separationDp = max(horizontalGapDp, verticalGapDp)
                val labelA = a.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "id=${a.id}"
                val labelB = b.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "id=${b.id}"
                assertTrue(
                    "Controls '$labelA' and '$labelB' gap ${separationDp}dp < 8dp",
                    separationDp >= 7.9f,
                )
            }
        }
    }

    private fun isAncestorOf(
        ancestor: SemanticsNode,
        descendant: SemanticsNode,
    ): Boolean {
        var current = descendant.parent
        while (current != null) {
            if (current.id == ancestor.id) return true
            current = current.parent
        }
        return false
    }

    private fun assertDrawerLabelsUnclipped(
        labels: List<String>,
        contextLabel: String,
    ) {
        for (label in labels) {
            val interaction = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            val layout = measureTextLayout(label)
            val bounds = interaction.fetchSemanticsNode().boundsInRoot
            val lastLine = (layout.lineCount - 1).coerceAtLeast(0)
            val maxLineWidth =
                (0 until layout.lineCount)
                    .maxOfOrNull { line -> layout.getLineRight(line) - layout.getLineLeft(line) }
                    ?: 0f
            val diag =
                "size=${layout.size}, maxLineW=$maxLineWidth, " +
                    "ellipsized=${layout.isLineEllipsized(lastLine)}, lines=${layout.lineCount}, bounds=$bounds"
            assertFalse("Label '$label' ellipsized ($contextLabel; $diag)", layout.isLineEllipsized(lastLine))
            assertTrue(
                "Label '$label' line width exceeded laid-out width ($contextLabel; $diag)",
                maxLineWidth <= layout.size.width + 0.5f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h752dp-xhdpi")
    fun compact320dpAt2xFontScaleAvoidsClippingAndKeeps8dpGaps() {
        var discoverClicks = 0
        var manageClicks = 0
        var settingsClicks = 0

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 2f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 752.dp)) {
                        FeedPickerDrawerContent(
                            pinnedFeedInfos = sampleFeeds(),
                            selectedPinnedIndex = 0,
                            onDiscoverFeeds = { discoverClicks++ },
                            onManageFeeds = { manageClicks++ },
                            onNavigateToCircles = {},
                            onNavigateToBookmarks = {},
                            onNavigateToLists = {},
                            onNavigateToProfile = {},
                            onNavigateToSettings = { settingsClicks++ },
                        )
                    }
                }
            }
        }

        assertDrawerLabelsUnclipped(
            labels = listOf("Discover", "Manage", "Circles", "Saved", "Lists", "Profile", "Settings"),
            contextLabel = "320dp 2.0x",
        )
        assertDrawerLabelsUnclipped(
            labels = listOf("Switch timelines or customize your home bar"),
            contextLabel = "320dp 2.0x subtitle",
        )

        val discoverNode = compose.onNodeWithText("Discover").fetchSemanticsNode()
        val manageNode = compose.onNodeWithText("Manage").fetchSemanticsNode()
        val circlesNode = compose.onNodeWithText("Circles").fetchSemanticsNode()
        assertEquals(Role.Button, discoverNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(Role.Button, manageNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(Role.Button, circlesNode.config.getOrNull(SemanticsProperties.Role))

        val headerBottomDp = max(discoverNode.touchBoundsInRoot.bottom, manageNode.touchBoundsInRoot.bottom) / 2f
        val circlesTopDp = circlesNode.touchBoundsInRoot.top / 2f
        assertTrue(
            "Gap between Discover/Manage ($headerBottomDp) and Circles ($circlesTopDp) must be >= 8dp",
            circlesTopDp - headerBottomDp >= 7.9f,
        )

        assertAllTargetsAndGapsAccessible(density = 2f)

        compose.onNodeWithText("Discover").performClick()
        compose.onNodeWithText("Manage").performClick()
        compose.onNodeWithText("Settings").performClick()
        assertEquals(1, discoverClicks)
        assertEquals(1, manageClicks)
        assertEquals(1, settingsClicks)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun standardPhoneKeepsSideBySideActionPairs() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(modifier = Modifier.size(width = 360.dp, height = 800.dp)) {
                        FeedPickerDrawerContent(
                            pinnedFeedInfos = sampleFeeds(),
                            selectedPinnedIndex = 0,
                            onNavigateToCircles = {},
                        )
                    }
                }
            }
        }

        val discover = compose.onNodeWithText("Discover").fetchSemanticsNode().touchBoundsInRoot
        val manage = compose.onNodeWithText("Manage").fetchSemanticsNode().touchBoundsInRoot
        assertEquals("Discover and Manage should align side-by-side at 1.0x", discover.top, manage.top, 1f)
        assertTrue("Discover and Manage horizontal gap >= 8dp", (manage.left - discover.right) / 2f >= 7.9f)

        val profile = compose.onNodeWithText("Profile").fetchSemanticsNode().touchBoundsInRoot
        val settings = compose.onNodeWithText("Settings").fetchSemanticsNode().touchBoundsInRoot
        assertEquals("Profile and Settings should align side-by-side at 1.0x", profile.top, settings.top, 1f)
        assertTrue("Profile and Settings horizontal gap >= 8dp", (settings.left - profile.right) / 2f >= 7.9f)

        assertAllTargetsAndGapsAccessible(density = 2f)
    }

    @Test
    @Config(qualifiers = "w320dp-h752dp-xhdpi")
    fun rtlCompactAt2xFontScaleKeepsLabelsUnclippedAndTargetsSpaced() {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 2f, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                CatbirdTheme(dynamicColor = false) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 752.dp)) {
                        FeedPickerDrawerContent(
                            pinnedFeedInfos = sampleFeeds(),
                            selectedPinnedIndex = 0,
                            onNavigateToCircles = {},
                        )
                    }
                }
            }
        }

        assertDrawerLabelsUnclipped(
            labels = listOf("Discover", "Manage", "Circles", "Saved", "Lists", "Profile", "Settings"),
            contextLabel = "RTL 320dp 2.0x",
        )
        assertAllTargetsAndGapsAccessible(density = 2f)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-xhdpi")
    fun shortLandscapeViewportFallsBackToUnifiedScrollableDrawer() {
        var settingsClicked = false

        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.5f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 360.dp)) {
                        FeedPickerDrawerContent(
                            pinnedFeedInfos = sampleFeeds(),
                            selectedPinnedIndex = 0,
                            onNavigateToCircles = {},
                            onNavigateToSettings = { settingsClicked = true },
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Your Feeds", useUnmergedTree = true).assertIsDisplayed()
        compose
            .onNodeWithText("Settings")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(settingsClicked)
    }

    @Test
    @Config(qualifiers = "w140dp-h752dp-xhdpi")
    fun narrowDrawerStacksActionPairsVerticallyWhenHalfColumnCannotFit() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 2f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(modifier = Modifier.size(width = 140.dp, height = 752.dp)) {
                        FeedPickerDrawerContent(
                            pinnedFeedInfos = sampleFeeds(),
                            selectedPinnedIndex = 0,
                            onNavigateToCircles = {},
                        )
                    }
                }
            }
        }

        val discover = compose.onNodeWithText("Discover").fetchSemanticsNode().touchBoundsInRoot
        val manage = compose.onNodeWithText("Manage").fetchSemanticsNode().touchBoundsInRoot
        assertTrue(
            "Expected Discover (${discover.bottom}) to stack above Manage (${manage.top}) with >= 8dp gap",
            (manage.top - discover.bottom) / 2f >= 7.9f,
        )
        val profile = compose.onNodeWithText("Profile").fetchSemanticsNode().touchBoundsInRoot
        val settings = compose.onNodeWithText("Settings").fetchSemanticsNode().touchBoundsInRoot
        assertTrue(
            "Expected Profile (${profile.bottom}) to stack above Settings (${settings.top}) with >= 8dp gap",
            (settings.top - profile.bottom) / 2f >= 7.9f,
        )
    }
}
