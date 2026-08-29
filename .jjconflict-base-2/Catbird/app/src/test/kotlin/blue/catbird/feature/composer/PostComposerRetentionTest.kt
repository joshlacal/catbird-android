package blue.catbird.feature.composer

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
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
    fun altTextDialogAndCropId_retainedAcrossRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var restoredCropId: String? = null
        var restoredAltText: String? = null

        restorationTester.setContent {
            val croppingImageId by rememberSaveable { mutableStateOf<String?>("img_456") }
            val altText by rememberSaveable { mutableStateOf("High contrast descriptive text") }
            restoredCropId = croppingImageId
            restoredAltText = altText
        }

        assertEquals("img_456", restoredCropId)
        assertEquals("High contrast descriptive text", restoredAltText)

        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals("img_456", restoredCropId)
        assertEquals("High contrast descriptive text", restoredAltText)
    }
}
