package blue.catbird.feature.chat.bluesky

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import blue.catbird.domain.model.BlueskyMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MessageActionsSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `copy text completes clipboard write before dismissing and unmounting sheet`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboardManager =
            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.clearPrimaryClip()

        var showSheet by mutableStateOf(true)
        val message =
            BlueskyMessage(
                id = "msg-1",
                rev = "rev-1",
                senderDid = "did:plc:alice",
                text = "Hello Bluesky DM",
                sentAt = Date(),
            )

        composeTestRule.setContent {
            MaterialTheme {
                if (showSheet) {
                    MessageActionsSheet(
                        message = message,
                        isRequest = false,
                        onDismiss = { showSheet = false },
                        onReact = {},
                        onReply = {},
                        onDeleteForSelf = {},
                        onReport = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Copy text").performClick()
        composeTestRule.waitForIdle()

        assertFalse("Sheet must be dismissed after copying", showSheet)
        val copiedText =
            clipboardManager.primaryClip
                ?.getItemAt(0)
                ?.text
                ?.toString()
        assertEquals("Hello Bluesky DM", copiedText)
    }
}
