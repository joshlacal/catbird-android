package blue.catbird.feature.chat

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.feature.chat.components.MlsRichMessageContent
import blue.catbird.mls.MLSAudioEmbedData
import blue.catbird.mls.MLSGifEmbedData
import blue.catbird.mls.MLSGroupInvitationEmbedData
import blue.catbird.mls.MLSLinkEmbedData
import blue.catbird.mls.MLSPostEmbedData
import blue.catbird.mls.ParsedMlsMessage
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.LocalAccessibilityPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MlsRichEmbedCardsComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `post embed card renders author, summary, 48dp touch target, and navigates to AT-URI`() {
        var clickedUri: String? = null
        val parsed =
            ParsedMlsMessage.PostMessage(
                embed =
                    MLSPostEmbedData(
                        uri = "at://did:plc:alice1234567/app.bsky.feed.post/3kpost",
                        authorDid = "did:plc:alice1234567",
                        authorHandle = "alice.bsky.social",
                        authorDisplayName = "Alice",
                        text = "Encrypted chat post sharing works!",
                        likeCount = 7,
                    ),
                caption = "Check this out",
            )

        composeRule.setContent {
            MaterialTheme {
                MlsRichMessageContent(
                    messageId = "m-post",
                    parsed = parsed,
                    bubbleTextColor = Color.Black,
                    isOwn = false,
                    onPostClick = { clickedUri = it },
                )
            }
        }

        composeRule.onNodeWithText("Check this out").assertIsDisplayed()
        composeRule.onNodeWithText("Alice").assertIsDisplayed()
        composeRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed()
        composeRule.onNodeWithText("Encrypted chat post sharing works!").assertIsDisplayed()
        composeRule.onNodeWithText("7 likes").assertIsDisplayed()

        val card = composeRule.onNodeWithTag("mls_embed_post_card")
        card.assertIsDisplayed()
        card.assertHeightIsAtLeast(48.dp)
        card.performClick()
        assertEquals("at://did:plc:alice1234567/app.bsky.feed.post/3kpost", clickedUri)
    }

    @Test
    fun `link embed card renders domain, title, description, 48dp touch target, and blocks unsafe schemes`() {
        var openedUrl: String? = null
        val httpsLink =
            ParsedMlsMessage.LinkMessage(
                embed =
                    MLSLinkEmbedData(
                        url = "https://catbird.blue/docs",
                        title = "Catbird Protocol Docs",
                        description = "Specifications for MLS clean-chat",
                        domain = "catbird.blue",
                    ),
                caption = "",
            )

        composeRule.setContent {
            MaterialTheme {
                MlsRichMessageContent(
                    messageId = "m-link",
                    parsed = httpsLink,
                    bubbleTextColor = Color.Black,
                    isOwn = false,
                    onExternalUrlClick = { openedUrl = it },
                )
            }
        }

        composeRule.onNodeWithText("catbird.blue").assertIsDisplayed()
        composeRule.onNodeWithText("Catbird Protocol Docs").assertIsDisplayed()
        composeRule.onNodeWithText("Specifications for MLS clean-chat").assertIsDisplayed()
        val card = composeRule.onNodeWithTag("mls_embed_link_card")
        card.assertHeightIsAtLeast(48.dp)
        card.performClick()
        assertEquals("https://catbird.blue/docs", openedUrl)
    }

    @Test
    fun `link embed card refuses javascript scheme taps`() {
        var openedUrl: String? = null
        val unsafeLink =
            ParsedMlsMessage.LinkMessage(
                embed = MLSLinkEmbedData(url = "javascript:alert(1)", title = "Untrusted"),
                caption = "",
            )

        composeRule.setContent {
            MaterialTheme {
                MlsRichMessageContent(
                    messageId = "m-unsafe",
                    parsed = unsafeLink,
                    bubbleTextColor = Color.Black,
                    isOwn = false,
                    onExternalUrlClick = { openedUrl = it },
                )
            }
        }

        composeRule.onNodeWithTag("mls_embed_link_card").performClick()
        assertNull(openedUrl)
    }

    @Test
    fun `gif embed card honors reduceMotion and exposes 48dp tap target`() {
        var openedGifUrl: String? = null
        val gifMessage =
            ParsedMlsMessage.GifMessage(
                embed =
                    MLSGifEmbedData(
                        tenorUrl = "https://tenor.com/view/catbird-99",
                        mp4Url = "https://media.tenor.com/catbird.mp4",
                        title = "Dancing Bird",
                    ),
                caption = "",
            )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalAccessibilityPreferences provides AccessibilityPreferences(reduceMotion = true),
            ) {
                MaterialTheme {
                    MlsRichMessageContent(
                        messageId = "m-gif",
                        parsed = gifMessage,
                        bubbleTextColor = Color.Black,
                        isOwn = false,
                        onExternalUrlClick = { openedGifUrl = it },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Dancing Bird").assertIsDisplayed()
        composeRule.onNodeWithText("Motion reduced · Tap to open GIF").assertIsDisplayed()
        val card = composeRule.onNodeWithTag("mls_embed_gif_card")
        card.assertHeightIsAtLeast(48.dp)
        card.performClick()
        assertEquals("https://tenor.com/view/catbird-99", openedGifUrl)
    }

    @Test
    fun `group invitation card navigates to conversation review without auto-accepting`() {
        var navigatedConvoId: String? = null
        val inviteMessage =
            ParsedMlsMessage.GroupInvitationMessage(
                embed =
                    MLSGroupInvitationEmbedData(
                        authorityDid = "did:web:chat.catbird.blue",
                        conversationId = "11111111-2222-4333-8444-555555555555",
                        invitationTransitionId = "66666666-7777-4888-9999-aaaaaaaaaaaa",
                        invitedByDid = "did:plc:alice1234567",
                        invitedByDeviceId = "bbbbbbbb-cccc-4ddd-8eee-ffffffffffff",
                        recipientDid = "did:plc:bob987654321",
                    ),
                caption = "Come join the team room",
            )

        composeRule.setContent {
            MaterialTheme {
                MlsRichMessageContent(
                    messageId = "m-invite",
                    parsed = inviteMessage,
                    bubbleTextColor = Color.Black,
                    isOwn = false,
                    onConversationInviteClick = { navigatedConvoId = it },
                )
            }
        }

        composeRule.onNodeWithText("Come join the team room").assertIsDisplayed()
        composeRule.onNodeWithText("Group invitation").assertIsDisplayed()
        val card = composeRule.onNodeWithTag("mls_embed_group_invite_card")
        card.assertHeightIsAtLeast(48.dp)
        card.performClick()
        assertEquals("11111111-2222-4333-8444-555555555555", navigatedConvoId)
    }

    @Test
    fun `audio embed renders voice bubble plus optional caption and transcript`() {
        val audioMessage =
            ParsedMlsMessage.AudioMessage(
                embed =
                    MLSAudioEmbedData(
                        blobId = "audio-blob-1",
                        key = "aw==",
                        iv = "aXY=",
                        sha256 = "deadbeef",
                        durationMs = 4_200L,
                        waveform = listOf(0.2f, 0.7f, 0.4f),
                        transcript = "Quick voice note from iPhone",
                    ),
                caption = "Listen when free",
            )

        composeRule.setContent {
            MaterialTheme {
                MlsRichMessageContent(
                    messageId = "m-audio",
                    parsed = audioMessage,
                    bubbleTextColor = Color.Black,
                    isOwn = false,
                )
            }
        }

        composeRule.onNodeWithText("Listen when free").assertIsDisplayed()
        composeRule.onNodeWithTag("mls_embed_audio_transcript").assertIsDisplayed()
        composeRule.onNodeWithText("Quick voice note from iPhone").assertIsDisplayed()
    }
}
