package blue.catbird

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.MlsSdkManager
import blue.catbird.navigation.InternalNotificationIntentAuth
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.File

/** The external actor submits an ordinary signed erasure only after the original Activity shows
 * both controls. Keeping this Activity mounted catches stale plaintext cached by the open view. */
internal fun verifyOpenMessageRemoval(
    context: Context, manager: MlsSdkManager, client: CatbirdMlsClient,
    did: String, conversation: String, removedId: String, guardId: String, removedText: String, guardText: String,
): JSONObject {
    val ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    val intent = InternalNotificationIntentAuth.attachToken(
        Intent(context, MainActivity::class.java)
            .putExtra("notification_route", "conversation/$conversation")
            .putExtra("notification_recipient_did", did),
    )
    val ready = File(context.filesDir, "chat-open-marker-ready")
    val committed = File(context.filesDir, "chat-open-marker-committed")
    ready.delete()
    committed.delete()
    manager.sync()
    ActivityScenario.launch<MainActivity>(intent).use { scenario ->
        var original: MainActivity? = null
        scenario.onActivity { original = it }
        val removed = By.text(removedText)
        val guard = By.text(guardText)
        assertTrue("Missing baseline in the open chat", ui.wait(Until.hasObject(removed), 60_000))
        assertTrue("Missing guard in the open chat", ui.wait(Until.hasObject(guard), 15_000))
        assertTrue(ui.takeScreenshot(File(context.filesDir, "chat-open-before.png")))
        ready.writeText("ready")
        val deadline = SystemClock.elapsedRealtime() + 20 * 60_000
        while (!committed.isFile && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(500)
        assertTrue("External signed erasure was not confirmed", committed.isFile)
        manager.sync()
        val stored = client.listMessages(conversation, null, 100u).map { it.messageId }
        assertTrue("Guard absent from native history", guardId in stored)
        assertFalse("Erased row is still in native history", removedId in stored)
        assertTrue("Open chat retained erased plaintext", ui.wait(Until.gone(removed), 20_000))
        assertTrue("Open chat lost its independent guard", ui.hasObject(guard))
        scenario.onActivity { assertTrue("Conversation Activity was recreated", it === original) }
        assertTrue(ui.takeScreenshot(File(context.filesDir, "chat-open-after.png")))
    }
    return JSONObject().put("removed", removedId).put("visibleGuard", guardId)
        .put("sameActivity", true).put("verifiedNativeHistory", true)
}
