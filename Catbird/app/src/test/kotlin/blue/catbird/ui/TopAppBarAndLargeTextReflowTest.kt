package blue.catbird.ui

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.UiPreferences
import blue.catbird.domain.model.FeedAuthor
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedReason
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.QuotePost
import blue.catbird.feature.profile.SuggestedFollowsRow
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.components.CatbirdTopAppBar
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import blue.catbird.ui.components.RepostHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class TopAppBarAndLargeTextReflowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun topBarStyles_returnSystemFontAcrossAllBreakpointsWhenSystemFontIsActive() {
        val scales = listOf(1.0f, 1.35f, 1.8f)
        val inlineStyles = mutableMapOf<Float, TextStyle>()
        val expressiveStyles = mutableMapOf<Float, TextStyle>()

        composeRule.setContent {
            CatbirdTheme(
                useEditorialTypography = false,
                dynamicColor = false,
                uiPreferences = UiPreferences(fontFamily = AppFontFamily.SYSTEM),
            ) {
                for (scale in scales) {
                    CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = scale)) {
                        inlineStyles[scale] = topBarInlineTitleStyle()
                        expressiveStyles[scale] = expressiveTopAppBarTitleStyle()
                    }
                }
            }
        }

        composeRule.runOnIdle {
            for (scale in scales) {
                val inline = requireNotNull(inlineStyles[scale])
                val expressive = requireNotNull(expressiveStyles[scale])
                assertEquals("Inline style at ${scale}x must use FontFamily.Default", FontFamily.Default, inline.fontFamily)
                assertEquals("Expressive style at ${scale}x must use FontFamily.Default", FontFamily.Default, expressive.fontFamily)
            }
            assertEquals(19.sp, inlineStyles[1.0f]?.fontSize)
            assertEquals(19.sp, inlineStyles[1.35f]?.fontSize)
            assertEquals(16.sp, inlineStyles[1.8f]?.fontSize)

            assertEquals(34.sp, expressiveStyles[1.0f]?.fontSize)
            assertEquals(22.sp, expressiveStyles[1.35f]?.fontSize)
            assertEquals(16.sp, expressiveStyles[1.8f]?.fontSize)
        }
    }

    @Test
    fun topBarStyles_returnRobotoFlexAcrossAllBreakpointsWhenThemeFontIsActive() {
        val scales = listOf(1.0f, 1.35f, 1.8f)
        val inlineStyles = mutableMapOf<Float, TextStyle>()
        val expressiveStyles = mutableMapOf<Float, TextStyle>()

        composeRule.setContent {
            CatbirdTheme(
                useEditorialTypography = false,
                dynamicColor = false,
                uiPreferences = UiPreferences(fontFamily = AppFontFamily.THEME),
            ) {
                for (scale in scales) {
                    CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = scale)) {
                        inlineStyles[scale] = topBarInlineTitleStyle()
                        expressiveStyles[scale] = expressiveTopAppBarTitleStyle()
                    }
                }
            }
        }

        composeRule.runOnIdle {
            for (scale in scales) {
                val inline = requireNotNull(inlineStyles[scale])
                val expressive = requireNotNull(expressiveStyles[scale])
                assertNotEquals("Inline style at ${scale}x must use Roboto Flex", FontFamily.Default, inline.fontFamily)
                assertNotEquals("Expressive style at ${scale}x must use Roboto Flex", FontFamily.Default, expressive.fontFamily)
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun catbirdTopAppBar_wrapsAtLargeTextAndEnforces48dpTouchTargets() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = baseDensity.density, fontScale = 1.6f)) {
                CatbirdTheme(
                    useEditorialTypography = false,
                    dynamicColor = false,
                    uiPreferences = UiPreferences(fontFamily = AppFontFamily.SYSTEM),
                ) {
                    Box(modifier = Modifier.width(360.dp)) {
                        CatbirdTopAppBar(
                            title = "Following Feed Preferences and Controls",
                            modifier = Modifier.testTag("catbird_top_bar"),
                            navigationIcon = {
                                IconButton(onClick = {}) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                }
                            },
                            actions = {
                                IconButton(onClick = {}) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "More options")
                                }
                            },
                        )
                    }
                }
            }
        }

        val minTargetPx = with(composeRule.density) { 48.dp.toPx() }
        composeRule.onNodeWithTag("catbird_top_bar").assertHeightIsAtLeast(80.dp)
        val backBounds = composeRule.onNodeWithContentDescription("Back").fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Back button touch width ${backBounds.width} >= $minTargetPx", backBounds.width >= minTargetPx)
        assertTrue("Back button touch height ${backBounds.height} >= $minTargetPx", backBounds.height >= minTargetPx)
        val moreBounds = composeRule.onNodeWithContentDescription("More options").fetchSemanticsNode().touchBoundsInRoot
        assertTrue("More button touch width ${moreBounds.width} >= $minTargetPx", moreBounds.width >= minTargetPx)
        assertTrue("More button touch height ${moreBounds.height} >= $minTargetPx", moreBounds.height >= minTargetPx)

        val titleResults = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText("Following Feed Preferences and Controls")
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(titleResults)
        val layout = titleResults.first()
        assertEquals(2, layout.layoutInput.maxLines)
        assertEquals(FontFamily.Default, layout.layoutInput.style.fontFamily)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun catbirdTopAppBar_composableTitleOverloadSupportsInlineSearchInput() {
        composeRule.setContent {
            CatbirdTheme(useEditorialTypography = false, dynamicColor = false) {
                CatbirdTopAppBar(
                    title = {
                        OutlinedTextField(
                            value = "atproto",
                            onValueChange = {},
                            singleLine = true,
                            modifier = Modifier.testTag("inline_search"),
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = {}) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                )
            }
        }

        composeRule.onNodeWithTag("inline_search").assertIsDisplayed()
        composeRule.onNodeWithText("atproto").assertIsDisplayed()
    }

    private fun textLayoutFor(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results)
        return results.first()
    }

    private fun sampleSuggestedProfiles(): List<ProfileView> =
        listOf(
            ProfileView(
                did = "did:plc:marcus",
                handle = "mlindqvist.bsky.social",
                displayName = "Marcus Lindqvist-Sorensen",
                avatarUrl = null,
                description = null,
                isFollowing = false,
            ),
            ProfileView(
                did = "did:plc:priya",
                handle = "priyanair.bsky.social",
                displayName = "Priya Nair-Chatterjee",
                avatarUrl = null,
                description = null,
                isFollowing = true,
            ),
        )

    private fun assertSuggestedFollowsReflowAt(scale: Float) {
        val profiles = sampleSuggestedProfiles()
        val minTargetPx = with(composeRule.density) { 48.dp.toPx() }
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = baseDensity.density, fontScale = scale)) {
                CatbirdTheme(useEditorialTypography = false, dynamicColor = false) {
                    Box(modifier = Modifier.width(360.dp)) {
                        SuggestedFollowsRow(
                            visible = true,
                            profiles = profiles,
                            onProfileClick = {},
                            onToggleFollow = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        val followBounds =
            composeRule.onNodeWithContentDescription("Follow @mlindqvist.bsky.social").fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Follow touch height ${followBounds.height} >= $minTargetPx at ${scale}x", followBounds.height >= minTargetPx)
        val unfollowBounds =
            composeRule.onNodeWithContentDescription("Unfollow @priyanair.bsky.social").fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Unfollow touch height ${unfollowBounds.height} >= $minTargetPx at ${scale}x", unfollowBounds.height >= minTargetPx)

        val nameLayout = textLayoutFor("Marcus Lindqvist-Sorensen")
        assertEquals("Display name should allow 2 lines at ${scale}x", 2, nameLayout.layoutInput.maxLines)

        val followLayout = textLayoutFor("Follow")
        assertFalse("Follow button label must not clip vertically at ${scale}x", followLayout.didOverflowHeight)
    }

    @Test
    fun suggestedFollowsRow_at150PercentFontScale_has48dpButtonsAndTwoLineWrapping() {
        assertSuggestedFollowsReflowAt(1.5f)
    }

    @Test
    fun suggestedFollowsRow_at200PercentFontScale_has48dpButtonsAndTwoLineWrapping() {
        assertSuggestedFollowsReflowAt(2.0f)
    }

    private fun sampleQuotedPostCard(): PostCardData {
        val quote =
            QuotePost(
                uri = "at://did:plc:quote/app.bsky.feed.post/1",
                cid = "cid-quote",
                author =
                    FeedAuthor(
                        did = "did:plc:quote",
                        handle = "dr.elenavancekowalski.bsky.social",
                        displayName = "Dr. Elena Vance-Kowalski",
                        avatarUrl = null,
                    ),
                text = "Portable identity matters.",
                indexedAt = "2026-12-27T00:00:00Z",
                embed = null,
            )
        return PostCardData(
            authorName = "Maximilian Thornton-Hayes",
            authorHandle = "maxthornton.bsky.social",
            authorAvatarUrl = null,
            authorDid = "did:plc:max",
            text = "Reading through the latest AT Protocol federation notes this morning.",
            timeAgo = "14m",
            postUri = "at://did:plc:max/app.bsky.feed.post/1",
            embed = FeedEmbed.Record(quote),
        )
    }

    @Test
    fun postCard_andRepostHeader_wrapLongAuthorMetadataAtLargeFontScale() {
        val post = sampleQuotedPostCard()
        val repost =
            FeedReason.Repost(
                by =
                    FeedAuthor(
                        did = "did:plc:reposter",
                        handle = "alexandra.longhandle.bsky.social",
                        displayName = "Alexandra Montgomery-Whitaker",
                        avatarUrl = null,
                    ),
                indexedAt = "2026-12-27T00:00:00Z",
            )

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = 1.8f)) {
                CatbirdTheme(useEditorialTypography = false, dynamicColor = false) {
                    Box(modifier = Modifier.width(360.dp)) {
                        androidx.compose.foundation.layout.Column {
                            RepostHeader(repost = repost, onClick = {})
                            PostCard(post = post, onPostClick = {})
                        }
                    }
                }
            }
        }

        val authorLayout = textLayoutFor("Maximilian Thornton-Hayes")
        assertTrue("Post author name must allow multi-line wrapping at 1.8x", authorLayout.layoutInput.maxLines >= 2)
        assertFalse("Post author name must not clip vertically at 1.8x", authorLayout.didOverflowHeight)

        val handleLayout = textLayoutFor("@maxthornton.bsky.social")
        assertTrue("Post author handle must allow multi-line wrapping at 1.8x", handleLayout.layoutInput.maxLines >= 2)

        val repostLayout = textLayoutFor("Reposted by Alexandra Montgomery-Whitaker")
        assertEquals(2, repostLayout.layoutInput.maxLines)
    }
}
