package blue.catbird.ui.components

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.data.repository.SelfProfileRecord
import blue.catbird.data.settings.UiPreferences
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.domain.model.ProfileViewerState
import blue.catbird.feature.composer.ComposerLinkPreviewCard
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.profile.EditProfileScreen
import blue.catbird.feature.profile.EditProfileViewModel
import blue.catbird.theme.CatbirdDarkScheme
import blue.catbird.theme.CatbirdLightScheme
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.TrueBlackScheme
import blue.catbird.theme.withSystemContrast
import blue.catbird.ui.video.VideoFullscreenOverlayChrome
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MediaOverlayControlsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun contrastRatio(
        fg: Color,
        bg: Color,
    ): Double {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun overlayTokens_areOpaqueAndExceed3To1ContrastAcrossAllAppearances() {
        val schemes =
            listOf(
                CatbirdLightScheme,
                CatbirdDarkScheme,
                TrueBlackScheme,
                CatbirdLightScheme.withSystemContrast(1f),
                CatbirdDarkScheme.withSystemContrast(1f),
                TrueBlackScheme.withSystemContrast(1f),
            )

        for (scheme in schemes) {
            assertEquals("Overlay container must be fully opaque", 1f, scheme.inverseSurface.alpha)
            assertEquals("Overlay icon tint must be fully opaque", 1f, scheme.inverseOnSurface.alpha)
            val ratio = contrastRatio(scheme.inverseOnSurface, scheme.inverseSurface)
            assertTrue("Overlay icon contrast ($ratio) must be >= 3.0:1", ratio >= 3.0)
        }
    }

    @Test
    fun mediaOverlayIconButton_enforces48dpLayoutTargetAndHighContrastFlag() {
        var clicked = false
        var highContrastDetected = false

        composeTestRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                uiPreferences = UiPreferences(increaseContrast = true),
            ) {
                highContrastDetected = isHighContrastOverlayEnabled()
                Box(modifier = Modifier.background(Color.White)) {
                    MediaOverlayIconButton(
                        onClick = { clicked = true },
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close overlay",
                    )
                }
            }
        }

        assertTrue("High-contrast accommodation must be detected", highContrastDetected)
        val button = composeTestRule.onNodeWithContentDescription("Close overlay").assertIsDisplayed()
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val bounds = button.getUnclippedBoundsInRoot()
        assertTrue("Width (${bounds.right - bounds.left}) must be >= 48.dp", bounds.right - bounds.left >= 48.dp)
        assertTrue("Height (${bounds.bottom - bounds.top}) must be >= 48.dp", bounds.bottom - bounds.top >= 48.dp)
        button.performClick()
        assertTrue("Click callback must run", clicked)
    }

    @Test
    fun videoFullscreenOverlayChrome_topContent_rendersOpaqueCloseAndPipWithoutAltButton() {
        var dismissed = false
        var enteredPip = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack) {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    VideoFullscreenOverlayChrome(
                        onDismiss = { dismissed = true },
                        showPipButton = true,
                        onEnterPip = { enteredPip = true },
                        alt = null,
                    )
                }
            }
        }

        val closeNode = composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        val closeBounds = closeNode.getUnclippedBoundsInRoot()
        assertTrue("Close width >= 48.dp", closeBounds.right - closeBounds.left >= 48.dp)
        assertTrue("Close height >= 48.dp", closeBounds.bottom - closeBounds.top >= 48.dp)
        closeNode.performClick()
        assertTrue(dismissed)

        val pipNode = composeTestRule.onNodeWithContentDescription("Picture in Picture").assertIsDisplayed()
        val pipBounds = pipNode.getUnclippedBoundsInRoot()
        assertTrue("PiP width >= 48.dp", pipBounds.right - pipBounds.left >= 48.dp)
        assertTrue("PiP height >= 48.dp", pipBounds.bottom - pipBounds.top >= 48.dp)
        pipNode.performClick()
        assertTrue(enteredPip)

        composeTestRule.onNodeWithText("ALT").assertDoesNotExist()
    }

    @Test
    fun videoFullscreenOverlayChrome_standardContent_rendersAltTextButtonAndOpensDescriptionDialog() {
        val videoAlt = "A red cardinal perched on a snowy cedar branch"
        var dismissed = false

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.Dim) {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    VideoFullscreenOverlayChrome(
                        onDismiss = { dismissed = true },
                        showPipButton = true,
                        onEnterPip = {},
                        alt = videoAlt,
                    )
                }
            }
        }

        composeTestRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Picture in Picture").assertIsDisplayed()

        composeTestRule.onNodeWithText("ALT").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText(videoAlt).assertIsDisplayed()
        composeTestRule.onNodeWithText("Close").performClick()
        assertTrue("Closing description dialog must keep fullscreen video open", !dismissed)
    }

    @Test
    fun editProfileScreen_rendersOpaqueBannerAndAvatarOverlaysWith48dpClearTargets() {
        val viewModel = createLoadedEditProfileViewModelWithMedia()
        var containerColor = Color.Transparent
        var contentColor = Color.Transparent

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                containerColor = MaterialTheme.colorScheme.inverseSurface
                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    EditProfileScreen(onBack = {}, viewModel = viewModel)
                }
            }
        }
        composeTestRule.waitForIdle()

        assertTrue(
            "EditProfileScreen overlay icon contrast must be >= 3.0:1 over white photos",
            containerColor.alpha == 1f && contrastRatio(contentColor, containerColor) >= 3.0,
        )

        composeTestRule.onNodeWithContentDescription("Edit banner").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Edit avatar").assertIsDisplayed()

        val clearBanner = composeTestRule.onNodeWithContentDescription("Clear banner").assertIsDisplayed()
        val clearBannerBounds = clearBanner.getUnclippedBoundsInRoot()
        assertTrue("Clear banner width >= 48.dp", clearBannerBounds.right - clearBannerBounds.left >= 48.dp)
        assertTrue("Clear banner height >= 48.dp", clearBannerBounds.bottom - clearBannerBounds.top >= 48.dp)

        val clearAvatar = composeTestRule.onNodeWithContentDescription("Clear avatar").assertIsDisplayed()
        val clearAvatarBounds = clearAvatar.getUnclippedBoundsInRoot()
        assertTrue("Clear avatar width >= 48.dp", clearAvatarBounds.right - clearAvatarBounds.left >= 48.dp)
        assertTrue("Clear avatar height >= 48.dp", clearAvatarBounds.bottom - clearAvatarBounds.top >= 48.dp)
    }

    @Test
    fun composerLinkPreviewCard_rendersOpaque48dpRemoveButtonOverThumbnail() {
        var removed = false
        var containerColor = Color.Transparent
        var contentColor = Color.Transparent

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                containerColor = MaterialTheme.colorScheme.inverseSurface
                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                Box(modifier = Modifier.background(Color.White)) {
                    ComposerLinkPreviewCard(
                        url = "https://catbird.blue/guide",
                        resolvedLink =
                            ResolvedLink.External(
                                uri = "https://catbird.blue/guide",
                                title = "Catbird Guide",
                                description = "Getting started with Catbird",
                                thumbUrl = "https://catbird.blue/thumb.jpg",
                            ),
                        isLoading = false,
                        onRemoveLink = { removed = true },
                        linkPost = ComposerPostDraft(),
                        onChangeLinkText = null,
                    )
                }
            }
        }

        assertTrue(
            "Composer remove button contrast must be >= 3.0:1 over pure white thumbnails",
            containerColor.alpha == 1f && contrastRatio(contentColor, containerColor) >= 3.0,
        )

        val removeButton = composeTestRule.onNodeWithContentDescription("Remove link").assertIsDisplayed()
        val bounds = removeButton.getUnclippedBoundsInRoot()
        assertTrue("Remove link width >= 48.dp", bounds.right - bounds.left >= 48.dp)
        assertTrue("Remove link height >= 48.dp", bounds.bottom - bounds.top >= 48.dp)
        removeButton.performClick()
        assertTrue("Remove link callback must run", removed)
    }

    private fun createLoadedEditProfileViewModelWithMedia(): EditProfileViewModel {
        val profileRepository = mockk<ProfileRepository>(relaxed = true)
        val sessionManager = mockk<SessionManager>()
        val context = mockk<Context>(relaxed = true)
        every { sessionManager.getSession() } returns
            SessionData(
                did = "did:plc:alice",
                email = "alice@example.com",
                handle = "alice.bsky.social",
            )
        coEvery { profileRepository.getProfile("did:plc:alice") } returns
            Result.success(
                ProfileDetailed(
                    did = "did:plc:alice",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    description = "Birdwatcher",
                    avatarUrl = "https://example.com/avatar.jpg",
                    bannerUrl = "https://example.com/banner.jpg",
                    followersCount = 10,
                    followsCount = 5,
                    postsCount = 2,
                    viewer = ProfileViewerState.EMPTY,
                    labels = emptyList(),
                    indexedAt = null,
                ),
            )
        coEvery { profileRepository.getSelfProfileRecord() } returns
            Result.success(
                SelfProfileRecord(
                    cid = "bafy-test",
                    record = JsonObject(emptyMap()),
                ),
            )
        return EditProfileViewModel(
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            json = Json { ignoreUnknownKeys = true },
            context = context,
        )
    }
}
