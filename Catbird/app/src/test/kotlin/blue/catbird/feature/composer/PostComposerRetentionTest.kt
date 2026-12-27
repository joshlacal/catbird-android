package blue.catbird.feature.composer

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class PostComposerRetentionTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun composerCursorAndText_retainedAcrossRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)

        var observedTfv: TextFieldValue? = null

        restorationTester.setContent {
            val tfv by rememberSaveable(stateSaver = TextFieldValue.Saver) {
                mutableStateOf(TextFieldValue(text = "Hello Catbird!", selection = TextRange(5)))
            }
            observedTfv = tfv
        }

        assertEquals("Hello Catbird!", observedTfv?.text)
        assertEquals(TextRange(5), observedTfv?.selection)

        // Emulate orientation rotation
        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals("Hello Catbird!", observedTfv?.text)
        assertEquals(TextRange(5), observedTfv?.selection)
    }

    @Test
    fun altTextDialogAndCropTarget_retainedAcrossRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)
        val target = PendingCrop(CropTarget("post_123", "img_456", "file:///camera.jpg"))
        var initial: PendingCrop? = target
        var restoredTarget: PendingCrop? = null
        var restoredAltText: String? = null

        restorationTester.setContent {
            val cropping by rememberSaveable(stateSaver = PendingCrop.Saver) { mutableStateOf(initial) }
            val altText by rememberSaveable { mutableStateOf("High contrast descriptive text") }
            restoredTarget = cropping
            restoredAltText = altText
        }

        initial = null
        assertEquals(target, restoredTarget)
        assertEquals("High contrast descriptive text", restoredAltText)

        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals(target, restoredTarget)
        assertEquals("High contrast descriptive text", restoredAltText)
    }

    @Test
    fun languagePicker_retainsRegionalTagAndDefaultToggleAcrossMultiSelectAndRestore() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var currentLanguages by mutableStateOf(listOf("pt-BR"))
        val saved = mutableListOf<Pair<List<String>, Boolean>>()

        restorationTester.setContent {
            MaterialTheme {
                PostLanguagePicker(
                    current = currentLanguages,
                    history = emptyList(),
                    onSave = { tags, pin -> saved += tags to pin },
                    onDismiss = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("language-default"))
        composeTestRule.onNodeWithTag("language-default").assertIsOff().performClick()
        composeTestRule.onNodeWithTag("language-default").assertIsOn()

        // Toggling additional languages must not reset "Use for new posts".
        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("lang-es"))
        composeTestRule.onNodeWithTag("lang-es").assertIsOff().performClick()
        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("language-default"))
        composeTestRule.onNodeWithTag("language-default").assertIsOn()

        // Simulate upstream current languages no longer containing regional tag pt-BR across state restoration.
        currentLanguages = listOf("en")
        restorationTester.emulateSavedInstanceStateRestore()

        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("lang-pt-BR"))
        composeTestRule
            .onNodeWithTag("lang-pt-BR")
            .assertIsDisplayed()
            .assertIsOn()
        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("lang-es"))
        composeTestRule
            .onNodeWithTag("lang-es")
            .assertIsDisplayed()
            .assertIsOn()
        composeTestRule.onNodeWithTag("language-choices").performScrollToNode(hasTestTag("language-default"))
        composeTestRule.onNodeWithTag("language-default").assertIsOn()

        composeTestRule.onNodeWithContentDescription("Save languages").performClick()
        assertEquals(listOf(listOf("pt-BR", "es") to true), saved)
    }
}
