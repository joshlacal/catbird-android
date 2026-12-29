package blue.catbird.ui.lightbox

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.data.settings.UiPreferences
import blue.catbird.domain.model.FeedEmbed
import blue.catbird.domain.model.FeedImage
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.feature.profile.ProfileHeader
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.ui.components.AltBadge
import blue.catbird.ui.components.GifBadge
import blue.catbird.ui.components.PostEmbed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class UnifiedLightboxAndGalleryClampingTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun postEmbed_singleTallImage_clampsToTwoThirdsWithRoleButtonAndSourceKey() {
        val controller = LightboxController()
        val postUri = "at://did:plc:alice/app.bsky.feed.post/tall1"
        val embed =
            FeedEmbed.Images(
                images =
                    listOf(
                        FeedImage(
                            thumb = "https://example.com/tall-thumb.jpg",
                            fullsize = "https://example.com/tall-full.jpg",
                            alt = "",
                            aspectRatio = 100 to 400,
                        ),
                    ),
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) {
                CompositionLocalProvider(LocalLightboxController provides controller) {
                    Box(modifier = Modifier.width(360.dp)) {
                        PostEmbed(embed = embed, postUri = postUri)
                    }
                }
            }
        }

        val thumb =
            composeTestRule
                .onNodeWithContentDescription("Image 1 of 1")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val bounds = thumb.getUnclippedBoundsInRoot()
        val renderedRatio = (bounds.right - bounds.left).value / (bounds.bottom - bounds.top).value
        assertTrue(
            "Tall 1:4 single image ratio ($renderedRatio) must be clamped to [2/3, 3/2]",
            renderedRatio in (2f / 3f - 0.05f)..(3f / 2f + 0.05f),
        )

        thumb.performClick()
        val opened = controller.current.value
        assertNotNull("Clicking single image must open LightboxController", opened)
        assertEquals("post:$postUri", opened?.sourceKey)
        assertEquals(0, opened?.initialIndex)
        assertEquals("https://example.com/tall-full.jpg", opened?.images?.single()?.fullsizeUri)
    }

    @Test
    fun postEmbed_singleWideImage_clampsToThreeHalves() {
        val controller = LightboxController()
        val embed =
            FeedEmbed.Images(
                images =
                    listOf(
                        FeedImage(
                            thumb = "https://example.com/wide-thumb.jpg",
                            fullsize = "https://example.com/wide-full.jpg",
                            alt = "Wide panorama",
                            aspectRatio = 400 to 100,
                        ),
                    ),
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) {
                CompositionLocalProvider(LocalLightboxController provides controller) {
                    Box(modifier = Modifier.width(360.dp)) {
                        PostEmbed(embed = embed, postUri = "at://did:plc:alice/app.bsky.feed.post/wide1")
                    }
                }
            }
        }

        val thumb =
            composeTestRule
                .onNodeWithContentDescription("Wide panorama")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val bounds = thumb.getUnclippedBoundsInRoot()
        val renderedRatio = (bounds.right - bounds.left).value / (bounds.bottom - bounds.top).value
        assertTrue(
            "Wide 4:1 single image ratio ($renderedRatio) must be clamped to [2/3, 3/2]",
            renderedRatio in (2f / 3f - 0.05f)..(3f / 2f + 0.05f),
        )
    }

    @Test
    fun postEmbed_multiImage_usesPositionalFallbackRoleButtonAndSourceKey() {
        val controller = LightboxController()
        val postUri = "at://did:plc:alice/app.bsky.feed.post/multi1"
        val embed =
            FeedEmbed.Images(
                images =
                    listOf(
                        FeedImage(
                            thumb = "https://example.com/1-thumb.jpg",
                            fullsize = "https://example.com/1-full.jpg",
                            alt = "First photo",
                            aspectRatio = 100 to 100,
                        ),
                        FeedImage(
                            thumb = "https://example.com/2-thumb.jpg",
                            fullsize = "https://example.com/2-full.jpg",
                            alt = "",
                            aspectRatio = 100 to 100,
                        ),
                    ),
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true) {
                CompositionLocalProvider(LocalLightboxController provides controller) {
                    Box(modifier = Modifier.width(360.dp)) {
                        PostEmbed(embed = embed, postUri = postUri)
                    }
                }
            }
        }

        val secondThumb =
            composeTestRule
                .onNodeWithContentDescription("Image 2 of 2")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        secondThumb.performClick()

        val opened = controller.current.value
        assertNotNull(opened)
        assertEquals("post:$postUri", opened?.sourceKey)
        assertEquals(1, opened?.initialIndex)
    }

    private fun renderProfileHeader(
        controller: LightboxController,
        profile: ProfileDetailed,
    ) {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true) {
                CompositionLocalProvider(LocalLightboxController provides controller) {
                    ProfileHeader(
                        profile = profile,
                        isMe = false,
                        hasSession = true,
                        moderation = ModerationDecision(emptyList(), false),
                        resolvedLiveStatus = ResolvedLiveStatus.NOT_LIVE,
                        suggestedFollows = emptyList(),
                        showSuggestedFollows = false,
                        onFollow = {},
                        onUnfollow = {},
                        onUnblock = {},
                        onEditProfile = {},
                        onInviteFriends = {},
                        onMessage = {},
                        onFollowersClick = {},
                        onFollowingClick = {},
                        onKnownFollowersClick = {},
                        onShowModerationDetails = {},
                        onDismissSuggestedFollows = {},
                        onSuggestedProfileClick = {},
                        onSuggestedProfileToggleFollow = {},
                        onBack = {},
                        menu = {},
                    )
                }
            }
        }
    }

    @Test
    fun profileHeader_tappingBannerAndAvatar_opensLightboxControllerWithSourceKeyAndAlt() {
        val controller = LightboxController()
        val profile =
            ProfileDetailed(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                displayName = "Alice",
                description = "Photographer",
                avatarUrl = "https://example.com/alice-avatar.jpg",
                bannerUrl = "https://example.com/alice-banner.jpg",
                followersCount = 10,
                followsCount = 5,
                postsCount = 2,
                viewer = ProfileViewerState.EMPTY,
            )

        renderProfileHeader(controller, profile)

        composeTestRule
            .onNodeWithContentDescription("Alice's profile banner")
            .assertIsDisplayed()
            .performClick()

        val bannerRequest = controller.current.value
        assertNotNull("Banner tap must open LightboxController", bannerRequest)
        assertEquals("profile-banner:did:plc:alice", bannerRequest?.sourceKey)
        assertEquals("Alice's profile banner", bannerRequest?.images?.single()?.alt)
        assertEquals("https://example.com/alice-banner.jpg", bannerRequest?.images?.single()?.fullsizeUri)

        controller.close()

        composeTestRule
            .onNodeWithContentDescription("Alice's profile avatar")
            .assertIsDisplayed()
            .performClick()

        val avatarRequest = controller.current.value
        assertNotNull("Avatar tap must open LightboxController", avatarRequest)
        assertEquals("profile-avatar:did:plc:alice", avatarRequest?.sourceKey)
        assertEquals("Alice's profile avatar", avatarRequest?.images?.single()?.alt)
        assertEquals("https://example.com/alice-avatar.jpg", avatarRequest?.images?.single()?.fullsizeUri)
    }

    @Test
    fun lightboxOverlay_highContrastMode_renders48dpHeaderControlsPagerDotsAndOverflowMenu() {
        var sharedUri: String? = null
        var savedUri: String? = null
        val request =
            LightboxRequest(
                images =
                    listOf(
                        LightboxImage("https://example.com/1.jpg", null, "First"),
                        LightboxImage("https://example.com/2.jpg", null, "Second"),
                    ),
                initialIndex = 0,
                sourceKey = "post:test",
            )

        composeTestRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.Dim,
                uiPreferences = UiPreferences(increaseContrast = true),
                accessibilityPreferences = AccessibilityPreferences(systemContrast = 1f),
            ) {
                LightboxOverlay(
                    request = request,
                    onClose = {},
                    onSave = { savedUri = it },
                    onShare = { sharedUri = it },
                )
            }
        }

        val closeBtn = composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        val closeBounds = closeBtn.getUnclippedBoundsInRoot()
        assertTrue(closeBounds.right - closeBounds.left >= 48.dp)
        assertTrue(closeBounds.bottom - closeBounds.top >= 48.dp)

        composeTestRule.onNodeWithContentDescription("Image 1 of 2").assertIsDisplayed()

        val optionsBtn = composeTestRule.onNodeWithContentDescription("Image options").assertIsDisplayed()
        val optionsBounds = optionsBtn.getUnclippedBoundsInRoot()
        assertTrue(optionsBounds.right - optionsBounds.left >= 48.dp)
        assertTrue(optionsBounds.bottom - optionsBounds.top >= 48.dp)

        optionsBtn.performClick()
        composeTestRule.onNodeWithText("Share image").assertIsDisplayed().performClick()
        assertEquals("https://example.com/1.jpg", sharedUri)

        optionsBtn.performClick()
        composeTestRule.onNodeWithText("Save image").assertIsDisplayed().performClick()
        assertEquals("https://example.com/1.jpg", savedUri)
    }

    @Test
    fun altBadgeAndGifBadge_highContrastMode_preserve48dpAltTarget() {
        composeTestRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                uiPreferences = UiPreferences(increaseContrast = true),
            ) {
                AltBadge(text = "A perched catbird")
                GifBadge()
            }
        }

        val altBadge = composeTestRule.onNodeWithText("ALT").assertIsDisplayed()
        val bounds = altBadge.getUnclippedBoundsInRoot()
        assertTrue(bounds.right - bounds.left >= 48.dp)
        assertTrue(bounds.bottom - bounds.top >= 48.dp)
        composeTestRule.onNodeWithText("GIF").assertIsDisplayed()
    }
}
