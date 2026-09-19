package blue.catbird

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import blue.catbird.data.auth.SessionManager
import blue.catbird.di.DatabaseProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

@RunWith(AndroidJUnit4::class)
class LiveValidationTest {

    private lateinit var device: UiDevice
    private lateinit var targetPackage: String
    private lateinit var seededConversationLabel: String

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        targetPackage = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        seededConversationLabel = seedConversationNeedingRejoin()
        device.pressHome()
        device.waitForIdle()
        launchApp()
    }

    @Test
    fun manualRejoinTransitionsToRecovering_and_newConversationSearchCanSelectUser() {
        val rejoinConversation = waitForConversationNeedingRejoin(seededConversationLabel)
        clickCenter(rejoinConversation)

        waitForText("Request Rejoin", timeoutMs = 15_000).click()
        waitForText("Request manual rejoin?", timeoutMs = 10_000)

        val requestButtons = device.findObjects(By.text("Request Rejoin"))
        if (requestButtons.isEmpty()) {
            fail("Manual rejoin confirmation button was not found")
        }
        clickCenter(requestButtons.last())

        waitForText("Rejoin in progress", timeoutMs = 15_000)
        waitForText("Catbird is sending your manual rejoin request now.", timeoutMs = 15_000)

        device.pressBack()
        waitForDescription("Create new conversation", timeoutMs = 15_000).click()
        waitForText("New Conversation", timeoutMs = 10_000)

        val titleField = editTextAt(0) ?: throw AssertionError("Title field not found in New Conversation sheet")
        setNodeText(titleField, "Live Validation")

        val searchField = waitForSearchField()
            ?: throw AssertionError("Search field not found in New Conversation sheet")

        setNodeText(searchField, "josh.uno")

        val targetHandle = waitForText("josh.uno", timeoutMs = 10_000)
        clickCenter(targetHandle)
        device.waitForIdle()

        clickCenter(waitForCreateConversationButton(timeoutMs = 15_000))

        if (!device.wait(Until.gone(By.text("New Conversation")), 20_000)) {
            fail("New Conversation sheet did not dismiss after tapping Create Conversation")
        }
    }

    private fun launchApp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(targetPackage)
            ?: throw AssertionError("Launch intent for $targetPackage not found")
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
        if (device.wait(Until.hasObject(By.pkg(targetPackage)), 10_000)) {
            return
        }

        repeat(3) {
            device.pressBack()
            device.waitForIdle()
            if (device.wait(Until.hasObject(By.pkg(targetPackage)), 5_000)) {
                return
            }
        }

        throw AssertionError("Package $targetPackage did not appear within 25000ms")
    }

    private fun waitForConversationNeedingRejoin(
        preferredLabel: String?,
        timeoutMs: Long = 30_000
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val conversations = device.findObjects(By.descContains("Needs Rejoin"))
            if (!preferredLabel.isNullOrBlank()) {
                conversations.firstOrNull { node ->
                    node.contentDescription?.contains(preferredLabel) == true
                }?.let { return it }
            }
            if (conversations.isNotEmpty()) {
                return conversations.first()
            }
            device.waitForIdle()
            Thread.sleep(500)
        }
        throw AssertionError("No conversation requiring rejoin appeared within ${timeoutMs}ms")
    }

    private fun seedConversationNeedingRejoin(): String = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sessionManager = SessionManager(context)
        val did = sessionManager.getGatewaySession()?.did ?: sessionManager.getSession()?.did
        assumeTrue(
            "Live validation requires an authenticated gateway session on the emulator",
            did != null
        )
        val userDid = did!!
        val database = DatabaseProvider(context).getDatabase(userDid)
        val conversationDao = database.conversationDao()

        val conversations = conversationDao.getAllConversationsList(userDid)
        val targetConversation = conversations.firstOrNull {
            it.needsRejoin && it.title == "Cat"
        } ?: conversations.firstOrNull {
            it.needsRejoin && !isTransientValidationConversation(it.title)
        } ?: conversations.firstOrNull {
            it.isActive && it.title == "Cat"
        } ?: conversations.firstOrNull {
            it.isActive && !isTransientValidationConversation(it.title)
        } ?: conversations.firstOrNull {
            !isTransientValidationConversation(it.title)
        } ?: conversations.firstOrNull()
        assumeTrue(
            "Live validation requires at least one persisted conversation to seed manual rejoin",
            targetConversation != null
        )

        val now = Date()
        conversationDao.updateRejoinState(
            conversationID = targetConversation!!.conversationID,
            needsRejoin = true,
            requestedAt = now,
            updatedAt = now
        )

        targetConversation.title ?: targetConversation.conversationID
    }

    private fun isTransientValidationConversation(title: String?): Boolean {
        val normalized = title.orEmpty()
        return normalized.startsWith("ProbeSearch") || normalized.startsWith("Live Validation")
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

    private fun swipeUp() {
        val centerX = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78f).toInt()
        val endY = (device.displayHeight * 0.34f).toInt()
        device.swipe(centerX, startY, centerX, endY, 24)
    }

    private fun setNodeText(node: UiObject2, value: String) {
        node.javaClass.getMethod("setText", String::class.java).invoke(node, value)
    }
}
