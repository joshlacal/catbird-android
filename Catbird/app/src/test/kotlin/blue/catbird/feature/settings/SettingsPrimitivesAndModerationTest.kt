package blue.catbird.feature.settings

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import blue.catbird.data.settings.UiPreferences
import blue.catbird.feature.moderation.VerificationSettingsScreen
import blue.catbird.feature.moderation.VerificationSettingsUiState
import blue.catbird.feature.moderation.VerificationSettingsViewModel
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalCatbirdMaterials
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class SettingsPrimitivesAndModerationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val hasSwitchRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
    private val hasButtonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test
    fun `SettingsSwitchRow enforces 56dp minimum height`() {
        composeRule.setContent {
            CatbirdTheme(darkTheme = false, uiPreferences = UiPreferences()) {
                SettingsSwitchRow(
                    title = "Compact preference",
                    checked = false,
                    onCheckedChange = {},
                )
            }
        }

        composeRule
            .onNodeWithText("Compact preference")
            .assert(hasSwitchRole)
            .assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun `SettingsGroupCard uses opaque border in True Black and Increase Contrast modes`() {
        var lightNormalOpaque = true
        var trueBlackOpaque = false
        var lightHighContrastOpaque = false

        composeRule.setContent {
            CatbirdTheme(darkTheme = false, uiPreferences = UiPreferences(increaseContrast = false)) {
                lightNormalOpaque = LocalCatbirdMaterials.current.glassSubtle.isOpaqueFallback
                SettingsGroupCard { Text("Light normal") }
            }
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                uiPreferences = UiPreferences(increaseContrast = false),
            ) {
                trueBlackOpaque = LocalCatbirdMaterials.current.glassSubtle.isOpaqueFallback
                SettingsGroupCard { Text("True black") }
            }
            CatbirdTheme(
                darkTheme = false,
                uiPreferences = UiPreferences(increaseContrast = true),
            ) {
                lightHighContrastOpaque = LocalCatbirdMaterials.current.glassSubtle.isOpaqueFallback
                SettingsGroupCard { Text("Light high contrast") }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Light normal mode should use tonal elevation without opaque fallback", lightNormalOpaque)
        assertTrue("True Black mode must enable opaque border fallback", trueBlackOpaque)
        assertTrue("Increase Contrast mode must enable opaque border fallback", lightHighContrastOpaque)
    }

    @Test
    fun `SettingsNavigationRow exposes single 56dp button target and tabular value`() {
        var clicked = false
        composeRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, uiPreferences = UiPreferences()) {
                SettingsNavigationRow(
                    leadingIcon = Icons.Default.Inbox,
                    title = "Moderation inbox",
                    value = "3 unread",
                    onClick = { clicked = true },
                )
            }
        }

        val row = composeRule.onNodeWithText("Moderation inbox")
        row
            .assert(hasButtonRole)
            .assertHasClickAction()
            .assertHeightIsAtLeast(56.dp)
            .performClick()
        assertTrue(clicked)

        val valueNode = composeRule.onNodeWithText("3 unread", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        valueNode
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        val layout = layouts.first()
        assertEquals("tnum", layout.layoutInput.style.fontFeatureSettings)
    }

    @Test
    fun `ModerationHomeScreen renders live summary values for all seven moderation tool rows`() {
        val state =
            MutableStateFlow(
                ModerationHomeUiState(
                    isLoading = false,
                    adultContentEnabled = true,
                    moderationInboxUnreadCount = 3,
                    interactionDefaultsSummary = "Followers",
                    activeMutedWordsCount = 12,
                    subscribedModListsCount = 2,
                    mutedAccountsCount = 5,
                    blockedAccountsCount = 18,
                    verificationBadgesHidden = false,
                ),
            )
        val vm = mockk<ModerationHomeViewModel>(relaxed = true)
        every { vm.uiState } returns state

        composeRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, uiPreferences = UiPreferences()) {
                ModerationHomeScreen(
                    onNavigateBack = {},
                    onNavigateToModerationInbox = {},
                    moderationInboxTitle = { "Moderation inbox" },
                    viewModel = vm,
                )
            }
        }

        val expectedValues =
            listOf(
                "3 unread",
                "Followers",
                "12 active",
                "2 lists",
                "5 muted",
                "18 blocked",
                "Badges shown",
            )
        for (value in expectedValues) {
            composeRule.onNodeWithText(value, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `VerificationSettingsScreen exposes clickable Learn more link with 48dp target and scales switch at 200 percent`() {
        val state = MutableStateFlow(VerificationSettingsUiState(loading = false, hideBadges = false, saving = false))
        val vm = mockk<VerificationSettingsViewModel>(relaxed = true)
        every { vm.uiState } returns state
        every { vm.setHideBadges(any()) } answers { state.value = state.value.copy(hideBadges = firstArg()) }

        var openedUri: String? = null
        val uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    openedUri = uri
                }
            }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                LocalUriHandler provides uriHandler,
            ) {
                CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, uiPreferences = UiPreferences()) {
                    Box(modifier = Modifier.width(360.dp)) {
                        VerificationSettingsScreen(onBack = {}, viewModel = vm)
                    }
                }
            }
        }

        // Only the switch row is toggleable; "Learn more here." must NOT be toggleable.
        assertEquals(1, composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)

        val learnMore = composeRule.onNodeWithText("Learn more here.")
        learnMore
            .assert(hasButtonRole)
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals("https://bsky.social/about/blog/04-25-2024-verification", openedUri)

        val hideRow = composeRule.onNodeWithText("Hide verification badges")
        hideRow
            .assert(hasSwitchRole)
            .assertIsOff()
            .assertHeightIsAtLeast(56.dp)
            .performClick()
        hideRow.assertIsOn()
        verify { vm.setHideBadges(true) }

        val labelNode = composeRule.onNodeWithText("Hide verification badges", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        labelNode
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        val layout = layouts.first()
        assertFalse(
            "Switch title must not clip vertically at 200% font scale",
            layout.didOverflowHeight,
        )
        val rowBounds = hideRow.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Switch row height (${rowBounds.height}px) must accommodate full 200%-scaled text height (${layout.size.height}px)",
            rowBounds.height >= layout.size.height,
        )
    }
}
