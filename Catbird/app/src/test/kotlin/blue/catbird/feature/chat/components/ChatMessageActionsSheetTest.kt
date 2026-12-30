package blue.catbird.feature.chat.components

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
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

    @Test
    fun `more reactions button is shown when canReact is true and hidden when canReact is false`() {
        var canReact by mutableStateOf(true)

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Hello",
                    canReact = canReact,
                    canReply = true,
                    onDismiss = {},
                    onReact = {},
                    onReply = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More reactions").assertIsDisplayed()

        canReact = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("More reactions").assertDoesNotExist()
    }

    @Test
    fun `tapping more reactions opens picker without dismissing and choosing emoji reacts and dismisses`() {
        var reactedEmoji: String? = null
        var dismissed = false

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Custom emoji message",
                    canReact = true,
                    canReply = true,
                    onDismiss = { dismissed = true },
                    onReact = { reactedEmoji = it },
                    onReply = {},
                    emojiPickerContent = { onEmojiSelected ->
                        Button(onClick = { onEmojiSelected("🦄") }) {
                            Text("Pick unicorn")
                        }
                    },
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More reactions").performClick()
        composeTestRule.waitForIdle()

        assertFalse("Opening emoji picker must not dismiss sheet", dismissed)
        composeTestRule.onNodeWithText("Pick unicorn").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeTestRule.onNodeWithText("Reply").assertDoesNotExist()

        composeTestRule.onNodeWithText("Pick unicorn").performClick()
        composeTestRule.waitForIdle()

        assertEquals("🦄", reactedEmoji)
        assertTrue("Selecting an emoji must dismiss sheet", dismissed)
    }

    @Test
    fun `tapping Back in emoji picker returns to quick reactions and action rows`() {
        var dismissed = false

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Back test message",
                    canReact = true,
                    canReply = true,
                    onDismiss = { dismissed = true },
                    onReact = {},
                    onReply = {},
                    emojiPickerContent = { onEmojiSelected ->
                        Button(onClick = { onEmojiSelected("🚀") }) {
                            Text("Pick rocket")
                        }
                    },
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More reactions").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pick rocket").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Back").performClick()
        composeTestRule.waitForIdle()

        assertFalse("Navigating back from picker must not dismiss sheet", dismissed)
        composeTestRule.onNodeWithText("Pick rocket").assertDoesNotExist()
        CHAT_QUICK_REACTIONS.forEach { emoji ->
            composeTestRule.onNodeWithContentDescription("React with $emoji").assertIsDisplayed()
        }
        composeTestRule.onNodeWithContentDescription("More reactions").assertIsDisplayed()
        composeTestRule.onNodeWithText("Reply").assertIsDisplayed()
        composeTestRule.onNodeWithText("Copy text").assertIsDisplayed()
    }

    @Test
    fun `quick reactions with more reactions button keeps 48dp targets and 8dp gutters at narrow width`() {
        var pickerOpened = false
        composeTestRule.setContent {
            MaterialTheme {
                ChatQuickReactions(
                    onReact = {},
                    modifier = Modifier.width(250.dp),
                    onOpenEmojiPicker = { pickerOpened = true },
                )
            }
        }

        val descriptions = CHAT_QUICK_REACTIONS.map { "React with $it" } + "More reactions"
        val bounds =
            descriptions.map { description ->
                val node = composeTestRule.onNodeWithContentDescription(description)
                node.assertIsDisplayed()
                node.getUnclippedBoundsInRoot()
            }
        assertTrue(bounds.all { it.width >= 47.5.dp && it.height >= 47.5.dp })
        bounds.forEachIndexed { index, target ->
            bounds.drop(index + 1).forEach { next ->
                assertTrue(
                    next.left >= target.right + 7.5.dp ||
                        target.left >= next.right + 7.5.dp ||
                        next.top >= target.bottom + 7.5.dp,
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More reactions").performClick()
        composeTestRule.waitForIdle()
        assertTrue(pickerOpened)
    }

    @Test
    fun `translate action appears for non-blank text when onTranslate is provided, invokes callback, and dismisses`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val translateLabel = context.getString(R.string.chat_translate)
        var translatedText: String? = null
        var dismissed = false

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = "Bonjour le monde",
                    canReact = true,
                    canReply = true,
                    onDismiss = { dismissed = true },
                    onReact = {},
                    onReply = {},
                    onTranslate = { translatedText = it },
                )
            }
        }

        composeTestRule.onNodeWithText(translateLabel).assertIsDisplayed()
        composeTestRule.onNodeWithText(translateLabel).performClick()
        composeTestRule.waitForIdle()

        assertEquals("Bonjour le monde", translatedText)
        assertTrue(dismissed)
    }

    @Test
    fun `translate action is hidden when copyableText is blank or onTranslate is null`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val translateLabel = context.getString(R.string.chat_translate)
        var copyableText by mutableStateOf<String?>("   ")
        var onTranslate by mutableStateOf<((String) -> Unit)?>(value = {})

        composeTestRule.setContent {
            MaterialTheme {
                ChatMessageActionsSheet(
                    copyableText = copyableText,
                    canReact = true,
                    canReply = true,
                    onDismiss = {},
                    onReact = {},
                    onReply = {},
                    onTranslate = onTranslate,
                )
            }
        }

        composeTestRule.onNodeWithText(translateLabel).assertDoesNotExist()

        copyableText = "Hola"
        onTranslate = null
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(translateLabel).assertDoesNotExist()
    }
}
