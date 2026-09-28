package blue.catbird.feature.chat

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import blue.catbird.data.chat.MessageDraftStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class ChatDraftRetentionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun chatDraft_persistsAcrossConfigurationChangeAndRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)
        val draftStore = MessageDraftStore()
        val convoId = "test-convo-1"
        val typedMessage = "Draft message surviving rotation"
        lateinit var textState: androidx.compose.runtime.MutableState<String>

        restorationTester.setContent {
            val text = rememberSaveable(convoId) { mutableStateOf(draftStore.get(convoId)) }
            textState = text
            androidx.compose.material3.OutlinedTextField(
                value = text.value,
                onValueChange = {
                    text.value = it
                    draftStore.set(convoId, it)
                }
            )
        }

        // Simulate typing draft into Compose state
        composeTestRule.runOnIdle {
            textState.value = typedMessage
            draftStore.set(convoId, typedMessage)
        }
        assertEquals(typedMessage, textState.value)

        // Emulate Activity recreation / orientation change
        restorationTester.emulateSavedInstanceStateRestore()

        // Verify Compose state was properly preserved and restored by rememberSaveable
        assertEquals(typedMessage, textState.value)
        assertEquals(typedMessage, draftStore.get(convoId))
    }

    @Test
    fun multiPaneSwitching_retainsDraftsPerConversationId() {
        val draftStore = MessageDraftStore()
        val convoA = "convo_A"
        val convoB = "convo_B"

        draftStore.set(convoA, "Draft for Conversation A")
        draftStore.set(convoB, "Draft for Conversation B")

        assertEquals("Draft for Conversation A", draftStore.get(convoA))
        assertEquals("Draft for Conversation B", draftStore.get(convoB))

        draftStore.clear(convoA)
        assertEquals("", draftStore.get(convoA))
        assertEquals("Draft for Conversation B", draftStore.get(convoB))
    }
}
