package blue.catbird

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.di.DatabaseProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveComposeValidationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var userDid: String
    private lateinit var conversationDao: ConversationDao
    private lateinit var messageDao: MessageDao

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val session = SessionManager(context).getGatewaySession()
        assumeTrue(
            "Live validation requires an authenticated gateway session on the emulator",
            session != null
        )

        userDid = session!!.did
        val database = DatabaseProvider(context).getDatabase(userDid)
        conversationDao = database.conversationDao()
        messageDao = database.messageDao()

        waitForAuthenticatedUi()
    }

    @Test
    fun healthyConversationCanSendMessage_andReplyActionIsUnavailable() = runBlocking {
        val healthyConversation = conversationDao.getAllConversationsList(userDid)
            .firstOrNull { it.isActive && !it.needsRejoin }
        assertNotNull("Expected at least one healthy conversation for live send validation", healthyConversation)
        assertFalse("Healthy conversation unexpectedly requires rejoin", healthyConversation!!.needsRejoin)
        val conversationTitle = healthyConversation.title
            ?: throw AssertionError("Healthy conversation is missing a title")

        navigateToInbox()
        openConversation(conversationTitle)

        waitForTextFieldCountAtLeast(1)
        val message = "live-send-${System.currentTimeMillis()}"
        composeRule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(message)

        composeRule.onNodeWithContentDescription("Send message", useUnmergedTree = true)
            .assertExists()
            .assertIsEnabled()
            .performClick()

        val latestMessage = waitForLatestMessage(healthyConversation.conversationID, message, 30_000)
        assertNotNull("Expected latest message to persist after send", latestMessage)
        assertEquals("Latest persisted message text mismatch", message, latestMessage!!.plaintext)
        assertTrue("Latest persisted message was not marked sent", latestMessage.isSent)
        assertTrue("Latest persisted message was not marked delivered", latestMessage.isDelivered)

        waitForText(message)
        composeRule.onNodeWithText(message, useUnmergedTree = true)
            .performTouchInput { longClick() }

        composeRule.onNodeWithText("Copy", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("React", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Delete", useUnmergedTree = true).assertExists()
        assertTrue(
            "Reply action unexpectedly appeared in the Android message context menu",
            composeRule.onAllNodesWithText("Reply", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun newConversationSearchCanSelectUser_andCreateConversation() = runBlocking {
        val existingConversationIds = conversationDao.getAllConversationsList(userDid)
            .map { it.conversationID }
            .toSet()

        val uniqueTitle = "Live Validation ${System.currentTimeMillis()}"

        navigateToInbox()
        composeRule.onNodeWithContentDescription("Create new conversation", useUnmergedTree = true)
            .assertExists()
            .performClick()

        waitForText("New Conversation")
        waitForTextFieldCountAtLeast(3)

        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput(uniqueTitle)
        fields[2].performTextInput("josh.uno")

        composeRule.waitUntil(20_000) {
            composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodes(isToggleable()).onFirst().performClick()

        composeRule.onNodeWithText("Create Conversation", useUnmergedTree = true)
            .assertExists()
            .assertIsEnabled()
            .performClick()

        val createdConversation = waitForCreatedConversation(existingConversationIds, uniqueTitle, 30_000)
        assertNotNull("Expected a newly created conversation in Room after create flow", createdConversation)

        waitForText(uniqueTitle)
    }

    private fun waitForAuthenticatedUi(timeoutMs: Long = 30_000) {
        composeRule.waitUntil(timeoutMs) {
            isLoginVisible() || isInboxVisible() || isConversationDetailVisible()
        }

        if (isLoginVisible()) {
            throw AssertionError("App is at the login screen; gateway session was not restored")
        }
    }

    private fun navigateToInbox(timeoutMs: Long = 20_000) {
        waitForAuthenticatedUi(timeoutMs)

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isInboxVisible()) {
                return
            }

            if (isConversationDetailVisible()) {
                composeRule.onNodeWithContentDescription("Back", useUnmergedTree = true)
                    .performClick()
                continue
            }

            if (isLoginVisible()) {
                throw AssertionError("App returned to login while navigating to inbox")
            }

            composeRule.waitForIdle()
            Thread.sleep(250)
        }

        throw AssertionError("Conversation list did not appear within ${timeoutMs}ms")
    }

    private fun openConversation(title: String, timeoutMs: Long = 15_000) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onAllNodesWithText(title, useUnmergedTree = true).onFirst().performClick()
        composeRule.waitUntil(timeoutMs) {
            isConversationDetailVisible() &&
                composeRule.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForText(text: String, timeoutMs: Long = 15_000) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTextFieldCountAtLeast(count: Int, timeoutMs: Long = 10_000) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= count
        }
    }

    private fun isLoginVisible(): Boolean =
        composeRule.onAllNodesWithText("Handle or email", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun isInboxVisible(): Boolean =
        composeRule.onAllNodesWithContentDescription("Create new conversation", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()

    private fun isConversationDetailVisible(): Boolean =
        composeRule.onAllNodesWithContentDescription("Back", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
            composeRule.onAllNodesWithContentDescription("Refresh", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitForLatestMessage(
        conversationId: String,
        expectedPlaintext: String,
        timeoutMs: Long
    ): MessageEntity? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val latest = runBlocking { messageDao.getLatestMessage(conversationId) }
            if (latest?.plaintext == expectedPlaintext) {
                return latest
            }
            Thread.sleep(500)
        }
        return null
    }

    private fun waitForCreatedConversation(
        existingConversationIds: Set<String>,
        title: String,
        timeoutMs: Long
    ): ConversationEntity? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val created = runBlocking {
                conversationDao.getAllConversationsList(userDid)
                    .firstOrNull { it.conversationID !in existingConversationIds && it.title == title }
            }
            if (created != null) {
                return created
            }
            Thread.sleep(500)
        }
        return null
    }
}
