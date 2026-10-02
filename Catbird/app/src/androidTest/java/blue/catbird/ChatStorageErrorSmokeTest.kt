package blue.catbird

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import blue.catbird.feature.chat.ConversationListErrorView
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ChatStorageErrorSmokeTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun chatStorageErrorRendersAndRetries() {
        var retryCount = 0
        var errorState by mutableStateOf<String?>("Unable to load conversations. Tap to retry.")

        composeTestRule.setContent {
            CatbirdTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val currentError = errorState
                    if (currentError != null) {
                        ConversationListErrorView(
                            error = currentError,
                            onRetry = {
                                retryCount++
                                errorState = null
                            },
                            modifier = Modifier.testTag("conversation_error"),
                        )
                    }
                }
            }
        }

        // Verify error view, text, and retry button are displayed
        composeTestRule.onNodeWithTag("conversation_error").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unable to load conversations. Tap to retry.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()

        // Real screenshot capture with verifiable path
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetDir = instrumentation.targetContext.cacheDir
        targetDir.mkdirs()
        val screenshotFile = File(targetDir, "chat_storage_error_smoke.png")
        if (screenshotFile.exists()) {
            screenshotFile.delete()
        }
        val captured = device.takeScreenshot(screenshotFile)
        assertTrue("Screenshot capture failed at ${screenshotFile.absolutePath}", captured)
        assertTrue(
            "Screenshot file does not exist or is empty at ${screenshotFile.absolutePath}",
            screenshotFile.exists() && screenshotFile.length() > 0L,
        )

        // Exercise retry action
        composeTestRule.onNodeWithText("Retry").performClick()

        // Verify retry action was exercised and error dismissed
        composeTestRule.waitForIdle()
        assertEquals(1, retryCount)
        composeTestRule.onNodeWithTag("conversation_error").assertDoesNotExist()
    }
}
