package blue.catbird

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.feature.chat.ChatPhotoSelection
import blue.catbird.feature.chat.components.CHAT_QUICK_REACTIONS
import blue.catbird.feature.chat.components.ChatQuickReactions
import blue.catbird.feature.chat.components.PhotoReviewDialog
import blue.catbird.feature.composer.ComposerFooter
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComposerChatErgonomicsTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun landscapeKeepsPublishVisibleWhileAccessoriesScroll() {
        var sent = 0
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                Box(Modifier.width(320.dp)) {
                    ComposerFooter(
                        activePost = ComposerPostDraft(text = "A post"),
                        threadState = ComposerThreadState(),
                        requireAltText = false,
                        suggestedLanguage = null,
                        onAddPost = {},
                        onOpenPhotos = {},
                        onOpenVideo = {},
                        onOpenGif = {},
                        onOpenInteractionSettings = {},
                        onOpenLanguages = {},
                        onOpenLabels = {},
                        onAcceptLanguage = {},
                        onDismissLanguage = {},
                        isLandscape = true,
                        onPublish = { sent++ },
                        canPost = true,
                    )
                }
            }
        }
        val photo = ui.onNodeWithContentDescription("Add image").getUnclippedBoundsInRoot()
        val video = ui.onNodeWithContentDescription("Add video").getUnclippedBoundsInRoot()
        assertTrue(photo.width >= 47.5.dp && photo.height >= 47.5.dp)
        assertTrue(video.left - photo.right >= 7.5.dp)
        val publish = ui.onNodeWithText("Post")
        val before = publish.assertIsDisplayed().getUnclippedBoundsInRoot()
        ui.onNodeWithContentDescription("Interaction settings").performScrollTo().assertIsDisplayed()
        assertEquals(before, publish.assertIsDisplayed().getUnclippedBoundsInRoot())
        captureExpressiveScreen("composer-landscape-rail", ui.onRoot())
        publish.performClick()
        ui.runOnIdle { assertEquals(1, sent) }
    }

    @Test
    fun everyQuickReactionHasASeparateTargetAtNarrowWidths() {
        val chosen = mutableListOf<String>()
        ui.setContent {
            CatbirdTheme(dynamicColor = false) {
                ChatQuickReactions(onReact = { chosen.add(it) }, modifier = Modifier.width(250.dp))
            }
        }
        val bounds =
            CHAT_QUICK_REACTIONS.map { emoji ->
                val reaction = ui.onNodeWithContentDescription("React with $emoji")
                reaction.assertIsDisplayed().performClick()
                reaction.getUnclippedBoundsInRoot()
            }
        assertTrue(bounds.all { it.width >= 47.5.dp && it.height >= 47.5.dp })
        assertTrue(bounds.last().top > bounds.first().top)
        bounds.forEachIndexed { index, target ->
            bounds.drop(index + 1).forEach { next ->
                assertTrue(next.left >= target.right + 7.5.dp || target.left >= next.right + 7.5.dp || next.top >= target.bottom + 7.5.dp)
            }
        }
        ui.runOnIdle { assertEquals(CHAT_QUICK_REACTIONS, chosen) }
        captureExpressiveScreen("chat-reactions-narrow", ui.onRoot())
    }

    @Test
    fun selectedPhotoNeedsConfirmationAndCarriesCaptionAndDescription() {
        val submitted = mutableListOf<Pair<String, String>>()
        ui.setContent {
            var showing by remember { mutableStateOf(true) }
            CatbirdTheme(dynamicColor = false) {
                if (showing) {
                    PhotoReviewDialog(
                        selection = ChatPhotoSelection.Gallery(Uri.parse("android.resource://android/drawable/ic_menu_gallery")),
                        isSending = false,
                        error = null,
                        onDismiss = { showing = false },
                        onSend = { caption, alt -> submitted += caption to alt },
                    )
                }
            }
        }
        ui.onNode(hasText("Caption") and hasSetTextAction()).performTextInput("From the walk")
        ui.onNode(hasText("Alt text") and hasSetTextAction()).performTextInput("A woodpecker")
        captureExpressiveScreen("chat-photo-review", ui.onNode(isDialog()))
        ui.runOnIdle { assertTrue(submitted.isEmpty()) }
        ui.onNodeWithText("Send").performClick()
        ui.runOnIdle { assertEquals(listOf("From the walk" to "A woodpecker"), submitted) }
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Send photo").assertDoesNotExist()
    }
}
