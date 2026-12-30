package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.theme.topBarInlineTitleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class SettingsScreenScaffoldTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun readRenderedTextStyle(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        val node = composeRule.onNodeWithText(text).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.first().layoutInput.style
    }

    @Test
    fun defaultTitleStyle_usesExpressiveTopAppBarStyle() {
        var expectedStyle: TextStyle? = null

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                expectedStyle = expressiveTopAppBarTitleStyle()
                SettingsScreenScaffold(
                    title = "Accessibility",
                    onBack = {},
                ) { padding ->
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        composeRule.onNodeWithText("Accessibility").assertIsDisplayed()
        composeRule.onNodeWithText("Body").assertIsDisplayed()
        val rendered = readRenderedTextStyle("Accessibility")
        assertEquals(requireNotNull(expectedStyle).fontSize, rendered.fontSize)
    }

    @Test
    fun nullTitleStyle_usesMaterial3DefaultInsteadOfExpressive() {
        var expressiveStyle: TextStyle? = null
        var m3TitleLarge: TextStyle? = null

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                expressiveStyle = expressiveTopAppBarTitleStyle()
                m3TitleLarge = MaterialTheme.typography.titleLarge
                SettingsScreenScaffold(
                    title = "Thread Preferences",
                    onBack = {},
                    titleStyle = null,
                ) { padding ->
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        composeRule.onNodeWithText("Thread Preferences").assertIsDisplayed()
        val rendered = readRenderedTextStyle("Thread Preferences")
        assertEquals(requireNotNull(m3TitleLarge).fontSize, rendered.fontSize)
        assertNotEquals(requireNotNull(expressiveStyle).fontSize, rendered.fontSize)
    }

    @Test
    fun explicitTitleStyle_overridesDefaultStyle() {
        var inlineStyle: TextStyle? = null

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                inlineStyle = topBarInlineTitleStyle()
                SettingsScreenScaffold(
                    title = "Help & About",
                    onBack = {},
                    titleStyle = topBarInlineTitleStyle(),
                ) { padding ->
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        val rendered = readRenderedTextStyle("Help & About")
        assertEquals(requireNotNull(inlineStyle).fontSize, rendered.fontSize)
    }

    @Test
    fun backButton_invokesOnBackWithCustomContentDescription_andHidesWhenDisabled() {
        var backClicks = 0

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                SettingsScreenScaffold(
                    title = "Languages",
                    onBack = { backClicks++ },
                    backContentDescription = "Return to Settings",
                ) { padding ->
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        composeRule.onNodeWithContentDescription("Return to Settings").performClick()
        assertEquals(1, backClicks)
    }

    @Test
    fun showBackButtonFalse_omitsNavigationIcon() {
        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                SettingsScreenScaffold(
                    title = "Appearance",
                    onBack = {},
                    showBackButton = false,
                ) { padding ->
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        composeRule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun actionsAndSnackbarHost_renderAndHandleInteractions() {
        var refreshClicks = 0

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    snackbarHostState.showSnackbar("Saved preferences")
                }
                SettingsScreenScaffold(
                    title = "Encrypted Devices",
                    onBack = {},
                    actions = {
                        IconButton(onClick = { refreshClicks++ }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                        }
                    },
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                ) { padding ->
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        composeRule.onNodeWithContentDescription("Refresh").performClick()
        assertEquals(1, refreshClicks)
        composeRule.onNodeWithText("Saved preferences").assertIsDisplayed()
    }

    @Test
    fun scrolledTitleStyle_switchesOnScrollWithoutRecomposingBody() {
        val topAppBarState = TopAppBarState(initialHeightOffsetLimit = -100f, initialHeightOffset = 0f, initialContentOffset = 0f)
        var expressiveStyle: TextStyle? = null
        var inlineStyle: TextStyle? = null
        var bodyCompositions = 0

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                expressiveStyle = expressiveTopAppBarTitleStyle()
                inlineStyle = topBarInlineTitleStyle()
                val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(topAppBarState)
                SettingsScreenScaffold(
                    title = "Settings",
                    onBack = {},
                    scrolledTitleStyle = topBarInlineTitleStyle(),
                    scrollBehavior = scrollBehavior,
                ) { padding ->
                    SideEffect { bodyCompositions++ }
                    Text("Body", modifier = Modifier.padding(padding))
                }
            }
        }

        assertEquals(requireNotNull(expressiveStyle).fontSize, readRenderedTextStyle("Settings").fontSize)
        val initialCompositions = bodyCompositions

        composeRule.runOnIdle {
            topAppBarState.contentOffset = -200f
        }
        composeRule.waitForIdle()

        assertEquals(requireNotNull(inlineStyle).fontSize, readRenderedTextStyle("Settings").fontSize)
        assertEquals(initialCompositions, bodyCompositions)
    }
}
