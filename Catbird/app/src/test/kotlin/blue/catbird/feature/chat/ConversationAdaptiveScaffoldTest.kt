package blue.catbird.feature.chat

import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import blue.catbird.theme.AccessibilityPreferences
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConversationAdaptiveScaffoldTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun selectedConversation_mlsDataClass() {
        val mls1 = SelectedConversation.Mls("convo_123")
        val mls2 = SelectedConversation.Mls("convo_123")
        val mls3 = SelectedConversation.Mls("convo_456")

        assertEquals(mls1, mls2)
        assertEquals(mls1.hashCode(), mls2.hashCode())
        assertNotEquals(mls1, mls3)
        assertEquals("convo_123", mls1.conversationId)
    }

    @Test
    fun selectedConversation_blueskyDataClass() {
        val bsky1 = SelectedConversation.Bluesky("did:plc:alice/convo_789")
        val bsky2 = SelectedConversation.Bluesky("did:plc:alice/convo_789")
        val bsky3 = SelectedConversation.Bluesky("did:plc:bob/convo_999")

        assertEquals(bsky1, bsky2)
        assertEquals(bsky1.hashCode(), bsky2.hashCode())
        assertNotEquals(bsky1, bsky3)
        assertEquals("did:plc:alice/convo_789", bsky1.convoId)
    }

    @Test
    fun selectedConversation_parcelableRoundTrip() {
        val mlsOriginal: SelectedConversation = SelectedConversation.Mls("test_mls_id_abc")
        val mlsBundle = Bundle()
        mlsBundle.putParcelable("mls_key", mlsOriginal)
        val mlsRestored = mlsBundle.getParcelable<SelectedConversation>("mls_key")
        assertEquals(mlsOriginal, mlsRestored)

        val bskyOriginal: SelectedConversation = SelectedConversation.Bluesky("test_bsky_id_xyz")
        val bskyBundle = Bundle()
        bskyBundle.putParcelable("bsky_key", bskyOriginal)
        val bskyRestored = bskyBundle.getParcelable<SelectedConversation>("bsky_key")
        assertEquals(bskyOriginal, bskyRestored)
    }

    @Test
    fun chatBubbleMaxWidth_calculatedAsEightyPercentOfPaneWidth() {
        // Phone portrait (compact pane)
        val phonePaneWidth = 360.dp
        assertEquals(288.dp, calculateChatBubbleMaxWidth(phonePaneWidth))

        // Foldable unfolded / medium pane (e.g. 500dp detail pane)
        val foldableDetailPaneWidth = 500.dp
        assertEquals(400.dp, calculateChatBubbleMaxWidth(foldableDetailPaneWidth))

        // Tablet landscape (e.g. 800dp detail pane)
        val tabletDetailPaneWidth = 800.dp
        assertEquals(640.dp, calculateChatBubbleMaxWidth(tabletDetailPaneWidth))

        // Bubble width never exceeds 80% of detail pane width
        val testWidths = listOf(320.dp, 400.dp, 600.dp, 840.dp, 1024.dp)
        for (w in testWidths) {
            val bubbleMax = calculateChatBubbleMaxWidth(w)
            assertTrue("Bubble max ($bubbleMax) must be less than pane width ($w)", bubbleMax < w)
            assertEquals(w.value * 0.80f, bubbleMax.value, 0.001f)
        }
    }

    @Test
    fun conversationDetailPlaceholder_rendersLocalizedEmptyStateWithReduceMotionAndHighContrast() {
        composeTestRule.setContent {
            CatbirdTheme(
                dynamicColor = false,
                accessibilityPreferences = AccessibilityPreferences(reduceMotion = true, systemContrast = 1f),
            ) {
                ConversationDetailPlaceholder()
            }
        }
        composeTestRule.onNodeWithTag("conversation_detail_placeholder").assertIsDisplayed()
        composeTestRule.onNode(hasText("Select a conversation") and isHeading()).assertIsDisplayed()
        composeTestRule.onNodeWithText("Choose a conversation from the list to start chatting.").assertIsDisplayed()
    }
}
