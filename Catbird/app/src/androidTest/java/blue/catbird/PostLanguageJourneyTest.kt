package blue.catbird

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.LanguageSheet
import blue.catbird.feature.composer.PostLanguagePicker
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PostLanguageJourneyTest {
    @get:Rule val compose = createComposeRule()

    private val saved = mutableListOf<Pair<List<String>, Boolean>>()

    private fun show(
        locale: String,
        languages: List<String>,
        scale: Float = 2f,
    ) {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 720.dp)) then
                    DeviceConfigurationOverride.FontScale(scale) then
                    DeviceConfigurationOverride.Locales(LocaleList(locale)),
            ) {
                CatbirdTheme(dynamicColor = false, darkTheme = locale == "ja") {
                    Surface {
                        PostLanguagePicker(languages, listOf("ja,es", "en"), { tags, pin -> saved += tags to pin }, {})
                    }
                }
            }
        }
    }

    private fun button(tag: String) =
        compose
            .onNodeWithTag(tag)
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

    private fun option(tag: String) =
        compose.onNodeWithTag("language-choices").performScrollToNode(hasTestTag(tag)).let {
            compose
                .onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }

    private fun capture(name: String) = captureExpressiveScreen("languages-$name", compose.onNodeWithTag("language-picker"))

    @Test
    fun spanishSearchNativeNamesAtLargeTypeAndProtectLimit() {
        show("es", listOf("es", "en"), 1.6f)
        capture("es")
        button("language-search").performTextReplacement("日本語")
        option("lang-ja").assertIsOff().performClick()
        button("language-search").performTextReplacement("Deutsch")
        option("lang-de").assertIsNotEnabled()
        capture("es-limit")
        compose.onNodeWithContentDescription("Borrar búsqueda").performClick()
        option("lang-en").assertIsOn().performClick()
        button("language-search").performTextReplacement("Deutsch")
        option("lang-de").performClick()
        compose.onNodeWithContentDescription("Guardar idiomas").performClick()
        compose.runOnIdle { assertEquals(listOf(listOf("es", "ja", "de") to false), saved) }
    }

    @Test
    fun japaneseUntaggedCannotOverwriteDeviceDefault() {
        show("ja", listOf("pt-BR"))
        option("language-default").assertIsOff().performClick()
        option("lang-pt-BR").performClick()
        compose.onNodeWithTag("language-default").assertDoesNotExist()
        compose.onNodeWithText("言語タグなし").assertIsDisplayed()
        capture("ja-none")
        button("language-search").performTextReplacement("nothing-to-match")
        compose.onNodeWithText("一致する言語がありません").assertIsDisplayed()
        compose.onNodeWithContentDescription("言語を保存").performClick()
        compose.runOnIdle { assertEquals(listOf(emptyList<String>() to false), saved) }
    }

    @Test
    fun rightToLeftRestoresPreviousLanguageSetAndCanExplicitlyPin() {
        show("he", listOf("fr"))
        assertEquals(
            LayoutDirection.Rtl,
            compose
                .onNodeWithTag("language-picker")
                .fetchSemanticsNode()
                .layoutInfo
                .layoutDirection,
        )
        option("language-default").assertIsOff().performClick()
        option("recent-ja, es").performClick()
        option("language-default").assertIsOn()
        compose.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("lang-ja"))
        capture("rtl")
        compose.onNodeWithContentDescription("Save languages").performClick()
        compose.runOnIdle { assertEquals(listOf(listOf("ja", "es") to true), saved) }
    }

    @Test
    fun actualComposerFooterOpensSheetCancelKeepsSelectionAndSaveRemovesEnglish() {
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                var open by remember { mutableStateOf(false) }
                var thread by remember { mutableStateOf(ComposerThreadState(languages = listOf("en"))) }
                ComposerFooter(
                    activePost = thread.activePost,
                    threadState = thread,
                    requireAltText = false,
                    suggestedLanguage = null,
                    onAddPost = {},
                    onOpenPhotos = {},
                    onOpenVideo = {},
                    onOpenGif = {},
                    onOpenInteractionSettings = {},
                    onOpenLanguages = { open = true },
                    onOpenLabels = {},
                    onAcceptLanguage = {},
                    onDismissLanguage = {},
                )
                if (open) {
                    LanguageSheet(
                        current = thread.languages,
                        history = listOf("en", "es,ja"),
                        onSave = { codes, _ ->
                            thread = thread.copy(languages = codes)
                            open = false
                        },
                        onDismiss = { open = false },
                    )
                }
            }
        }
        compose.onNodeWithText("EN").performScrollTo().performClick()
        option("lang-en").performClick()
        compose.onNodeWithContentDescription("Cancel").performClick()
        compose.onNodeWithText("EN").performScrollTo().performClick()
        option("lang-en").assertIsOn()
        capture("phone")
        option("lang-en").performClick()
        compose.onNodeWithContentDescription("Save languages").performClick()
        compose.onNodeWithText("No language tags").performScrollTo().assertIsDisplayed()
    }
}
