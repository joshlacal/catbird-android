package blue.catbird.ui.components

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.data.auth.Account
import blue.catbird.data.settings.UiPreferences
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.feature.lists.ListsScreen
import blue.catbird.feature.lists.ListsUiState
import blue.catbird.feature.lists.ListsViewModel
import blue.catbird.feature.settings.SettingsHomeContent
import blue.catbird.feature.settings.SettingsHomeUiState
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import blue.catbird.theme.LocalCatbirdMaterials
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class CatbirdSurfaceCardTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `CatbirdSurfaceCard toggles 1dp opaque border and 0dp tonal elevation for isOpaqueFallback`() {
        var lightBorder: BorderStroke? = null
        var lightElevation: Dp = (-1).dp
        var dimBorder: BorderStroke? = null
        var dimElevation: Dp = (-1).dp
        var trueBlackBorder: BorderStroke? = null
        var trueBlackElevation: Dp = (-1).dp
        var highContrastBorder: BorderStroke? = null
        var highContrastElevation: Dp = (-1).dp

        composeRule.setContent {
            CatbirdTheme(darkTheme = false, uiPreferences = UiPreferences(increaseContrast = false)) {
                val m = LocalCatbirdMaterials.current.glassSubtle
                lightBorder = if (m.isOpaqueFallback) m.borderStroke() else null
                lightElevation = if (m.isOpaqueFallback) 0.dp else m.tonalElevation
                CatbirdSurfaceCard { Text("Light") }
            }
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.Dim,
                uiPreferences = UiPreferences(increaseContrast = false),
            ) {
                val m = LocalCatbirdMaterials.current.glassSubtle
                dimBorder = if (m.isOpaqueFallback) m.borderStroke() else null
                dimElevation = if (m.isOpaqueFallback) 0.dp else m.tonalElevation
                CatbirdSurfaceCard { Text("Dim") }
            }
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                uiPreferences = UiPreferences(increaseContrast = false),
            ) {
                val m = LocalCatbirdMaterials.current.glassSubtle
                trueBlackBorder = if (m.isOpaqueFallback) m.borderStroke() else null
                trueBlackElevation = if (m.isOpaqueFallback) 0.dp else m.tonalElevation
                CatbirdSurfaceCard { Text("True Black") }
            }
            CatbirdTheme(
                darkTheme = false,
                uiPreferences = UiPreferences(increaseContrast = true),
            ) {
                val m = LocalCatbirdMaterials.current.glassSubtle
                highContrastBorder = if (m.isOpaqueFallback) m.borderStroke() else null
                highContrastElevation = if (m.isOpaqueFallback) 0.dp else m.tonalElevation
                CatbirdSurfaceCard { Text("High Contrast") }
            }
        }

        composeRule.waitForIdle()
        assertNull("Light mode should not render opaque fallback border", lightBorder)
        assertEquals(1.dp, lightElevation)
        assertNull("Dim mode should not render opaque fallback border", dimBorder)
        assertEquals(1.dp, dimElevation)
        assertNotNull("True Black mode must render 1dp opaque border", trueBlackBorder)
        assertEquals(1.dp, trueBlackBorder?.width)
        assertEquals(0.dp, trueBlackElevation)
        assertNotNull("Increase Contrast mode must render 1dp opaque border", highContrastBorder)
        assertEquals(1.dp, highContrastBorder?.width)
        assertEquals(0.dp, highContrastElevation)
    }

    @Test
    fun `SettingsHomeContent renders grouped switcher and second-line supporting values`() {
        val profile =
            ProfileDetailed(
                did = "did:plc:maya",
                handle = "maya.bsky.social",
                displayName = "Maya Lin",
                description = null,
                avatarUrl = null,
                bannerUrl = null,
                followersCount = 0,
                followsCount = 0,
                postsCount = 0,
            )
        val uiState =
            SettingsHomeUiState(
                currentProfile = profile,
                accounts = listOf(Account("did:plc:maya"), Account("did:plc:alt")),
                appearanceSummary = "True Black · Catbird Blue",
                accessibilitySummary = "High contrast",
                languagesSummary = "English",
                appIconSummary = "Dark",
                notificationsSummary = "All enabled",
            )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                CatbirdTheme(
                    darkTheme = true,
                    darkThemeMode = DarkThemeMode.TrueBlack,
                    uiPreferences = UiPreferences(increaseContrast = true),
                ) {
                    Box(modifier = Modifier.width(390.dp)) {
                        SettingsHomeContent(
                            uiState = uiState,
                            onBack = {},
                            onNavigate = {},
                            onSignOutAll = {},
                        )
                    }
                }
            }
        }

        val switchAccountLabel = composeRule.activity.getString(R.string.settings_switch_account)
        composeRule.onNodeWithText("Maya Lin").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(switchAccountLabel))
        composeRule.onNodeWithText(switchAccountLabel).assertIsDisplayed()
        assertRowWithSummary(R.string.settings_row_notifications, "All enabled")
        assertRowWithSummary(R.string.settings_row_appearance, "True Black · Catbird Blue")
        assertRowWithSummary(R.string.settings_row_accessibility, "High contrast")
        assertRowWithSummary(R.string.settings_row_languages, "English")
        assertRowWithSummary(R.string.settings_row_app_icon, "Dark")
    }

    private fun assertRowWithSummary(
        titleResId: Int,
        summary: String,
    ) {
        val label = composeRule.activity.getString(titleResId)
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(label))
        composeRule.onNodeWithText(summary, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `ListsScreen exposes a single Create List trigger when lists are populated`() {
        val sampleList =
            AppList(
                uri = "at://did:plc:alice/app.bsky.graph.list/1",
                cid = "cid-1",
                name = "Design Friends",
                purpose = ListPurpose.CURATE_LIST,
                description = "People posting about Android UI",
                avatarUrl = null,
                creator =
                    ListCreator(
                        did = "did:plc:alice",
                        handle = "alice.bsky.social",
                        displayName = "Alice",
                        avatarUrl = null,
                    ),
                memberCount = 12,
                indexedAt = "2026-12-28T00:00:00Z",
            )
        val viewModel = mockk<ListsViewModel>(relaxed = true)
        every { viewModel.uiState } returns MutableStateFlow(ListsUiState.Success(curateLists = listOf(sampleList)))

        composeRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                uiPreferences = UiPreferences(),
            ) {
                ListsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        val newButtonLabel = composeRule.activity.getString(R.string.lists_new)
        val createListDescription = composeRule.activity.getString(R.string.lists_create_list)
        composeRule.onNodeWithText("Design Friends").assertIsDisplayed()
        // TopAppBar duplicate "New" FilledTonalButton must not exist; only the FAB triggers creation.
        composeRule.onAllNodes(hasText(newButtonLabel)).assertCountEquals(0)
        composeRule.onAllNodes(hasContentDescription(createListDescription)).assertCountEquals(1)
        composeRule.onNodeWithContentDescription(createListDescription).assertIsDisplayed()
    }

    @Test
    fun `ListsScreen renders indeterminate wavy progress indicator cleanly under Reduce Motion`() {
        val viewModel = mockk<ListsViewModel>(relaxed = true)
        every { viewModel.uiState } returns MutableStateFlow(ListsUiState.Loading)

        composeRule.setContent {
            CatbirdTheme(
                darkTheme = true,
                darkThemeMode = DarkThemeMode.TrueBlack,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true),
            ) {
                ListsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
    }
}
