package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.domain.search.SearchFilters
import blue.catbird.feature.chat.EncryptedChatReportCategory
import blue.catbird.feature.chat.EncryptedChatReportDialog
import blue.catbird.feature.composer.PostInteractionSettingsForm
import blue.catbird.feature.composer.VideoCaptionsSheet
import blue.catbird.feature.composer.state.ThreadgateSetting
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.search.AdvancedSearchSheet
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompactControlsTest {
    @get:Rule val ui = createComposeRule()

    private fun role(value: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, value)

    private fun SemanticsNodeInteraction.target() = assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

    @Test
    fun quoteSwitchInMirroredLayout() {
        var disabled by mutableStateOf(false)
        var changes = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            PostInteractionSettingsForm(
                                settings = listOf(ThreadgateSetting.Everybody),
                                quotesDisabled = disabled,
                                myLists = emptyList(),
                                onChange = { _, next ->
                                    disabled = next
                                    changes++
                                },
                            )
                        }
                    }
                }
            }
        }
        ui.onAllNodes(role(Role.Switch), useUnmergedTree = true).assertCountEquals(1)
        val toggle = ui.onNode(role(Role.Switch) and hasText("Allow quote posts"))
        toggle.target().assertIsOn().performClick()
        toggle.assertIsOff()
        ui.runOnIdle { assertEquals(1, changes) }
        ui.onNodeWithText("Everybody").target()
        captureExpressiveScreen("quote-switch-rtl", ui.onRoot())
    }

    @Test
    fun reportingExposesOneChoicePerCategory() {
        var result: String? = null
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                EncryptedChatReportDialog(title = "Report chat", onDismiss = {}, onSubmit = { result = it })
            }
        }
        val categories = EncryptedChatReportCategory.entries
        ui.onAllNodes(role(Role.RadioButton), useUnmergedTree = true).assertCountEquals(categories.size)
        categories.forEach { category ->
            val row = ui.onNode(role(Role.RadioButton) and hasText(category.label))
            row.performScrollTo().target().performClick()
            row.assertIsSelected()
        }
        captureExpressiveScreen("report-options", ui.onNode(isDialog()))
        ui.onNodeWithText("Submit Report").target().performClick()
        ui.runOnIdle { assertEquals(categories.last().reasonType, result) }
    }

    @Test
    fun filterChipsAndHeaderRemainReachable() {
        var applied = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                AdvancedSearchSheet(
                    q = "winter",
                    filters = SearchFilters(),
                    onSubmit = { _, _ -> applied++ },
                    onDismiss = {},
                )
            }
        }
        ui.onNodeWithText("Reset").target().performClick()
        ui.onNodeWithText("Apply").target()
        captureExpressiveScreen("search-header", ui.onNode(isDialog()))
        for (label in listOf("Replies only", "Has video", "Following")) {
            ui
                .onNodeWithText(label)
                .performScrollTo()
                .target()
                .performClick()
        }
        captureExpressiveScreen("search-options", ui.onNode(isDialog()))
        ui.onNodeWithContentDescription("Pick since date").performScrollTo().target()
        ui.onNodeWithContentDescription("Pick until date").performScrollTo().target()
        captureExpressiveScreen("search-dates", ui.onNode(isDialog()))
        ui
            .onNodeWithText("Add filter row")
            .performScrollTo()
            .target()
            .performClick()
        ui.onNodeWithContentDescription("Remove row").performScrollTo().target()
        ui.onNodeWithTag("search_filter_value_1").performScrollTo().assertWidthIsAtLeast(120.dp)
        captureExpressiveScreen("search-filter", ui.onNode(isDialog()))
        ui.onNodeWithContentDescription("Remove row").performClick()
        ui
            .onNodeWithText("Apply")
            .performScrollTo()
            .target()
            .performClick()
        ui.runOnIdle { assertEquals(1, applied) }
    }

    @Test
    fun captionsCanBeAddedAndDismissed() {
        var language: String? = null
        var dismissals = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                VideoCaptionsSheet(
                    captions = listOf("es", "fr", "ja").map { VideoCaption(it, "content://fixture/$it.vtt") },
                    defaultLanguage = "en",
                    error = null,
                    onPickFile = { language = it },
                    onRemove = {},
                    onDismiss = { dismissals++ },
                )
            }
        }
        ui.onNodeWithContentDescription("Remove es captions").performScrollTo().target()
        ui
            .onNodeWithTag("caption_add_button")
            .performScrollTo()
            .target()
            .performClick()
        val done = ui.onNodeWithText("Done").performScrollTo().target()
        captureExpressiveScreen("video-captions", ui.onNode(isDialog()))
        done.performClick()
        ui.runOnIdle {
            assertEquals("en", language)
            assertEquals(1, dismissals)
        }
    }
}
