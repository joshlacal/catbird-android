package blue.catbird.feature.chat.bluesky

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.domain.model.BlueskyMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `translate action appears for non-deleted non-blank message, invokes callback, and dismisses`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val translateLabel = context.getString(R.string.chat_translate)
        var translatedText: String? = null
        var dismissed = false
        val message =
            BlueskyMessage(
                id = "msg-2",
                rev = "rev-2",
                senderDid = "did:plc:alice",
                text = "こんにちは",
                sentAt = Date(),
            )

        composeTestRule.setContent {
            MaterialTheme {
                MessageActionsSheet(
                    message = message,
                    isRequest = false,
                    onDismiss = { dismissed = true },
                    onReact = {},
                    onReply = {},
                    onDeleteForSelf = {},
                    onReport = {},
                    onTranslate = { translatedText = it },
                )
            }
        }

        composeTestRule.onNodeWithText(translateLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(translateLabel).performClick()
        composeTestRule.waitForIdle()

        assertEquals("こんにちは", translatedText)
        assertTrue(dismissed)
    }

    @Test
    fun `translate action is hidden for deleted or blank messages`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val translateLabel = context.getString(R.string.chat_translate)
        var message by mutableStateOf(
            BlueskyMessage(
                id = "msg-3",
                rev = "rev-3",
                senderDid = "did:plc:alice",
                text = "Deleted text",
                sentAt = Date(),
                isDeleted = true,
            ),
        )

        composeTestRule.setContent {
            MaterialTheme {
                MessageActionsSheet(
                    message = message,
                    isRequest = false,
                    onDismiss = {},
                    onReact = {},
                    onReply = {},
                    onDeleteForSelf = {},
                    onReport = {},
                    onTranslate = {},
                )
            }
        }

        composeTestRule.onNodeWithText(translateLabel).assertDoesNotExist()

        message =
            BlueskyMessage(
                id = "msg-4",
                rev = "rev-4",
                senderDid = "did:plc:alice",
                text = "   ",
                sentAt = Date(),
                isDeleted = false,
            )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(translateLabel).assertDoesNotExist()
    }
}
