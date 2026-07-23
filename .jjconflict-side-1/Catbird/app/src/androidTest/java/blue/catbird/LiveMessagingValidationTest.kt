package blue.catbird

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import blue.catbird.data.auth.SessionManager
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
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveMessagingValidationTest {

    private lateinit var device: UiDevice
    private lateinit var targetPackage: String
    private lateinit var userDid: String

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        device = UiDevice.getInstance(instrumentation)
        targetPackage = context.packageName

        val session = SessionManager(context).getGatewaySession()
        assumeTrue(
            "Live validation requires an authenticated gateway session on the emulator",
            session != null
        )

        userDid = session!!.did

        launchApp()
        dismissUnexpectedSystemUI()
        waitForAppVisible()
    }

    @Test
    fun healthyConversationCanSendMessage_andReplyActionIsUnavailable() {
        runBlocking {
            val database = DatabaseProvider(InstrumentationRegistry.getInstrumentation().targetContext).getDatabase(userDid)
            val conversationDao = database.conversationDao()
            val messageDao = database.messageDao()

            val healthyConversation = conversationDao.getAllConversationsList(userDid)
                .firstOrNull { it.isActive && !it.needsRejoin }
            assertNotNull("Expected at least one healthy conversation for live send validation", healthyConversation)
            assertFalse("Healthy conversation unexpectedly requires rejoin", healthyConversation!!.needsRejoin)
            val conversationTitle = healthyConversation.title
                ?: throw AssertionError("Healthy conversation is missing a title")

            navigateToConversationList()
            openConversationFromInbox(conversationTitle)
            waitForText(conversationTitle, 15_000)

            val message = "live-send-${System.currentTimeMillis()}"
            val input = editTextAt(0) ?: throw AssertionError("Composer field not found in $conversationTitle conversation")
            setNodeText(input, message)

            val sendButton = waitForDescription("Send message", 10_000)
            clickCenter(sendButton)

            val latestMessage = waitForLatestMessage(messageDao, healthyConversation.conversationID, message, 25_000)
            assertNotNull("Expected latest message to persist after send", latestMessage)
            assertEquals("Latest persisted message text mismatch", message, latestMessage!!.plaintext)
            assertTrue("Latest persisted message was not marked sent", latestMessage.isSent)
            assertTrue("Latest persisted message was not marked delivered", latestMessage.isDelivered)

            val messageBubble = waitForText(message, 15_000)
            messageBubble.longClick()

            waitForText("Copy", 5_000)
            waitForText("React", 5_000)
            waitForText("Delete", 5_000)
            assertFalse(
                "Reply action unexpectedly appeared in the Android message context menu",
                device.wait(Until.hasObject(By.text("Reply")), 2_000)
            )
        }
    }

    @Test
    fun newConversationSearchCanSelectUser_andCreateConversation() {
        runBlocking {
            val database = DatabaseProvider(InstrumentationRegistry.getInstrumentation().targetContext).getDatabase(userDid)
            val conversationDao = database.conversationDao()
            val existingConversationIds = conversationDao.getAllConversationsList(userDid)
                .map { it.conversationID }
                .toSet()

            val uniqueTitle = "Live Validation ${System.currentTimeMillis()}"

            navigateToConversationList()
            waitForDescription("Create new conversation", 15_000).click()
            waitForText("New Conversation", 10_000)

            val titleField = editTextAt(0) ?: throw AssertionError("Title field not found in New Conversation sheet")
            setNodeText(titleField, uniqueTitle)

            val searchQueries = listOf("josh.uno", "j0sh", "j")
            var selectedUser = false

            for (query in searchQueries) {
                val searchField = waitForSearchField()
                    ?: throw AssertionError("Search field not found in New Conversation sheet")
                setNodeText(searchField, query)

                if (device.wait(Until.hasObject(By.clazz("android.widget.CheckBox")), 10_000)) {
                    val checkboxes = device.findObjects(By.clazz("android.widget.CheckBox"))
                    if (checkboxes.isNotEmpty()) {
                        clickCenter(checkboxes.first())
                        selectedUser = true
                        break
                    }
                }
            }

            assertTrue("No selectable user search result appeared for positive queries", selectedUser)

            clickCenter(waitForCreateConversationButton(15_000))
            assertTrue(
                "New Conversation sheet did not dismiss after create",
                device.wait(Until.gone(By.text("New Conversation")), 20_000)
            )

            val createdConversation = waitForCreatedConversation(conversationDao, existingConversationIds, uniqueTitle, 30_000)
            assertNotNull("Expected a newly created conversation in Room after create flow", createdConversation)

            waitForText(uniqueTitle, 15_000)
        }
    }

    private fun launchApp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        context.startActivity(intent)
    }

    private fun dismissUnexpectedSystemUI() {
        val dismissLabels = listOf("Got it", "Continue", "OK")
        dismissLabels.forEach { label ->
            device.findObject(By.text(label))?.click()
        }
    }

    private fun waitForAppVisible(timeoutMs: Long = 20_000) {
        if (!device.wait(Until.hasObject(By.pkg(targetPackage)), timeoutMs)) {
            throw AssertionError("Package $targetPackage did not appear within ${timeoutMs}ms")
        }
    }

    private fun navigateToConversationList(timeoutMs: Long = 20_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (device.hasObject(By.descContains("Conversation list"))) {
                return
            }

            if (device.hasObject(By.desc("Back")) || device.hasObject(By.text("Cat"))) {
                device.pressBack()
                device.waitForIdle()
                continue
            }

            if (!device.hasObject(By.pkg(targetPackage))) {
                launchApp()
            }

            device.waitForIdle()
            Thread.sleep(500)
        }

        throw AssertionError("Conversation list did not appear within ${timeoutMs}ms")
    }

    private fun openConversationFromInbox(title: String) {
        navigateToConversationList()
        val conversations = device.findObjects(By.descContains("Conversation with $title"))
        val conversation = conversations.firstOrNull { it.contentDescription?.contains("Needs Rejoin") != true }
            ?: conversations.firstOrNull()
            ?: device.findObjects(By.text(title)).firstOrNull()
            ?: throw AssertionError("Conversation '$title' not found in inbox")
        clickCenter(conversation)
    }

    private fun waitForText(text: String, timeoutMs: Long): UiObject2 =
        device.wait(Until.findObject(By.text(text)), timeoutMs)
            ?: throw AssertionError("Text '$text' did not appear within ${timeoutMs}ms")

    private fun waitForTextWithScroll(text: String, timeoutMs: Long): UiObject2 {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            device.findObject(By.text(text))?.let { return it }
            swipeUp()
            device.waitForIdle()
            Thread.sleep(300)
        }
        throw AssertionError("Text '$text' did not appear within ${timeoutMs}ms")
    }

    private fun waitForCreateConversationButton(timeoutMs: Long): UiObject2 {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            device.findObjects(By.clazz("android.widget.Button"))
                .firstOrNull { it.isClickable && it.isEnabled && it.visibleBounds.centerY() > device.displayHeight / 2 }
                ?.let { return it }
            swipeUp()
            device.waitForIdle()
            Thread.sleep(300)
        }
        throw AssertionError("Create Conversation button did not appear within ${timeoutMs}ms")
    }

    private fun waitForDescription(description: String, timeoutMs: Long): UiObject2 =
        device.wait(Until.findObject(By.desc(description)), timeoutMs)
            ?: throw AssertionError("Description '$description' did not appear within ${timeoutMs}ms")

    private fun editTextAt(index: Int): UiObject2? =
        device.findObjects(By.clazz("android.widget.EditText")).getOrNull(index)

    private fun waitForSearchField(timeoutMs: Long = 10_000): UiObject2? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val placeholder = device.findObject(By.text("Search users..."))
            val editText = placeholder?.let { findAncestorEditText(it) }
            if (editText != null) {
                return editText
            }
            swipeUp()
            device.waitForIdle()
            Thread.sleep(400)
        }
        return null
    }

    private fun findAncestorEditText(node: UiObject2): UiObject2? {
        var current: UiObject2? = node
        while (current != null) {
            if (current.className == "android.widget.EditText") {
                return current
            }
            current = current.parent
        }
        return null
    }

    private fun clickCenter(node: UiObject2) {
        runCatching {
            node.click()
        }.getOrElse {
            val bounds = node.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        device.waitForIdle()
    }

    private fun setNodeText(node: UiObject2, value: String) {
        node.click()
        node.setText(value)
        device.waitForIdle()
    }

    private fun findConversationByTitle(
        conversations: List<ConversationEntity>,
        title: String
    ): ConversationEntity? = conversations.firstOrNull { it.title == title }

    private fun swipeUp() {
        val centerX = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78f).toInt()
        val endY = (device.displayHeight * 0.34f).toInt()
        device.swipe(centerX, startY, centerX, endY, 24)
    }

    private suspend fun waitForLatestMessage(
        messageDao: blue.catbird.data.local.db.dao.MessageDao,
        conversationId: String,
        expectedPlaintext: String,
        timeoutMs: Long
    ): MessageEntity? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val latest = messageDao.getLatestMessage(conversationId)
            if (latest?.plaintext == expectedPlaintext) {
                return latest
            }
            Thread.sleep(500)
        }
        return null
    }

    private suspend fun waitForCreatedConversation(
        conversationDao: blue.catbird.data.local.db.dao.ConversationDao,
        existingConversationIds: Set<String>,
        title: String,
        timeoutMs: Long
    ): ConversationEntity? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val created = conversationDao.getAllConversationsList(userDid)
                .firstOrNull { it.conversationID !in existingConversationIds && it.title == title }
            if (created != null) {
                return created
            }
            Thread.sleep(500)
        }
        return null
    }
}
