package blue.catbird.feature.chat.components

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class ChatMessageActionsSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `encrypted space delivered message shows seven reactions, Reply, Copy text, and omits Delete and Report`() {
        var reactedEmoji: String? = null
        var replied = false
        var dismissed = false

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Encrypted hello",
                    canReact = true,
                    canReply = true,
                    onDismiss = { dismissed = true },
                    onReact = { reactedEmoji = it },
                    onReply = { replied = true },
                    onDeleteForSelf = null,
                    onReport = null,
                )
            }
        }

        CHAT_QUICK_REACTIONS.forEach { emoji ->
            composeTestRule.onNodeWithContentDescription("React with $emoji").assertIsDisplayed()
        }
        composeTestRule.onNodeWithText("Reply").assertIsDisplayed()
        composeTestRule.onNodeWithText("Copy text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete for me").assertDoesNotExist()
        composeTestRule.onNodeWithText("Report message").assertDoesNotExist()

        composeTestRule.onNodeWithContentDescription("React with 🔥").performClick()
        composeTestRule.waitForIdle()
        assertEquals("🔥", reactedEmoji)
        assertTrue(dismissed)
        assertFalse(replied)
    }

    @Test
    fun `pending or failed message hides reactions and Reply while keeping Copy text`() {
        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Pending encrypted message",
                    canReact = false,
                    canReply = false,
                    onDismiss = {},
                    onReact = {},
                    onReply = {},
                    onDeleteForSelf = null,
                    onReport = null,
                )
            }
        }

        CHAT_QUICK_REACTIONS.forEach { emoji ->
            composeTestRule.onNodeWithContentDescription("React with $emoji").assertDoesNotExist()
        }
        composeTestRule.onNodeWithText("Reply").assertDoesNotExist()
        composeTestRule.onNodeWithText("Copy text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete for me").assertDoesNotExist()
        composeTestRule.onNodeWithText("Report message").assertDoesNotExist()
    }

    @Test
    fun `Bluesky DM sheet shows Delete for me and Report message when callbacks are provided`() {
        var deleted = false
        var reported = false

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Bluesky DM text",
                    canReact = true,
                    canReply = true,
                    onDismiss = {},
                    onReact = {},
                    onReply = {},
                    onDeleteForSelf = { deleted = true },
                    onReport = { reported = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Reply").assertIsDisplayed()
        composeTestRule.onNodeWithText("Copy text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete for me").assertIsDisplayed()
        composeTestRule.onNodeWithText("Report message").assertIsDisplayed()

        composeTestRule.onNodeWithText("Report message").performClick()
        composeTestRule.waitForIdle()
        assertTrue(reported)
        assertFalse(deleted)
    }

    @Test
    fun `copy text writes clipboard before dismissing sheet`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboardManager =
            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.clearPrimaryClip()

        var showSheet by mutableStateOf(true)
        composeTestRule.setContent {
            MaterialTheme {
                if (showSheet) {
                    ChatMessageActionsSheet(
                        copyableText = "Secret message",
                        canReact = true,
                        canReply = true,
                        onDismiss = { showSheet = false },
                        onReact = {},
                        onReply = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Copy text").performClick()
        composeTestRule.waitForIdle()

        assertFalse("Sheet must be dismissed after copying", showSheet)
        val copied =
            clipboardManager.primaryClip
                ?.getItemAt(0)
                ?.text
                ?.toString()
        assertEquals("Secret message", copied)
    }
}
