package blue.catbird

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AuthState
import blue.catbird.mls.DirectRequestOutcome
import blue.catbird.mls.RequestConsent
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Android half of the `android-cli` runtime row. Android owns only the sender
 * account; the recipient is a separate actual CLI process with its own store.
 * Stages run in separate instrumentation processes so `verify` proves restart:
 *  - `send`:   activate sender, publish one encrypted introduction to the CLI DID.
 *  - `verify`: fresh process; observe acceptance and decrypt the CLI's reply,
 *              with the introduction retained exactly once.
 * Arguments: `stage`, `recipientDid`, `introduction` (send) / `reply` (verify).
 */
@RunWith(AndroidJUnit4::class)
class AndroidCliRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val evidence get() = File(context.filesDir, "t17-android-cli").apply { mkdirs() }

    private fun arg(name: String): String = requireNotNull(args.getString(name)) { "missing -e $name" }

    @Test fun stage() {
        check(BuildConfig.DEBUG && BuildConfig.REQUEST_FIXTURE_ENABLED && BuildConfig.APPLICATION_ID == "blue.catbird.requestst10")
        val manifest = Json.parseToJsonElement(File(context.filesDir, "request-fixture/transport.json").readText())
            .jsonObject.getValue("manifest").jsonObject
        check(manifest.getValue("fixtureOnly").jsonPrimitive.boolean)
        val sender = manifest.getValue("accounts").jsonArray.map { it.jsonObject }
            .single { it.getValue("label").jsonPrimitive.content == "alice" }.getValue("did").jsonPrimitive.content
        val recipient = arg("recipientDid")
        require(recipient != sender && recipient.endsWith(".request-fixture.catbird.blue"))
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        fun io(block: suspend () -> Unit) = runBlocking(Dispatchers.IO) { withTimeout(600_000) { block() } }
        suspend fun activate() {
            entry.auth().switchAccount(sender).getOrThrow()
            assertEquals(AuthState.Authenticated(sender), entry.auth().authState.value)
            entry.mls().ensureContext(sender)
            entry.binding().bind(sender)
        }
        when (arg("stage")) {
            "send" -> io {
                activate()
                val introduction = arg("introduction")
                val draft = entry.requests().createDraft(recipient, expectedOwner = sender)
                entry.requests().editDraft(draft.draftID, introduction, sender)
                val outcome = entry.requests().send(draft.draftID, sender)
                val details = when (outcome) {
                    is DirectRequestOutcome.TerminalNotPublished -> "code=${outcome.code} requestId=${outcome.requestId}"
                    else -> outcome.toString()
                }
                assertTrue("Publication must be acknowledged, got ${outcome.javaClass.simpleName}: $details", outcome is DirectRequestOutcome.RequestSent)
                val sent = outcome as DirectRequestOutcome.RequestSent
                val view = entry.requests().refresh(sent.conversationId, sender)
                assertEquals(RequestConsent.OUTGOING_PENDING, view.consent)
                assertFalse("Sender must not send ordinary messages before consent",
                    entry.requests().ordinarySendAllowed(sent.conversationId, sender))
                File(evidence, "sent.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("sender", sender); put("recipient", recipient)
                    put("conversationId", sent.conversationId); put("messageId", sent.messageId)
                    put("requestId", sent.requestId); put("consent", view.consent.name)
                }.toString())
            }
            "verify" -> {
                val cid = Json.parseToJsonElement(File(evidence, "sent.json").readText())
                    .jsonObject.getValue("conversationId").jsonPrimitive.content
                val introduction = arg("introduction")
                val reply = arg("reply")
                var observed = emptyList<String>()
                io {
                    activate()
                    withTimeout(120_000) {
                        while (true) {
                            entry.mls().getClientBridge().sync(true)
                            if (entry.requests().refresh(cid, sender).consent == RequestConsent.ACCEPTED) break
                            delay(1_000)
                        }
                    }
                    assertTrue(entry.requests().ordinarySendAllowed(cid, sender))
                    withTimeout(120_000) {
                        while (true) {
                            entry.mls().getClientBridge().sync(true)
                            observed = entry.mls().getClientBridge().messages(cid, 100, null).map { it.content }
                            if (reply in observed) break
                            delay(1_000)
                        }
                    }
                    assertEquals("introduction retained exactly once", 1, observed.count { it == introduction })
                    assertEquals("reply decrypted exactly once", 1, observed.count { it == reply })
                }
                File(evidence, "verify.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("conversationId", cid); put("consent", "ACCEPTED")
                    put("introductionCount", observed.count { it == introduction })
                    put("replyCount", observed.count { it == reply })
                    put("messageCount", observed.size)
                }.toString())
                // Actual conversation screen for this conversation must render the decrypted reply.
                blue.catbird.data.settings.SettingsRepository(context).onboardingCompleted = true
                compose.activityRule.scenario.onActivity { activity ->
                    activity.startActivity(
                        android.content.Intent(activity, MainActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra("conversationId", cid)
                    )
                }
                io { kotlinx.coroutines.delay(5_000) }
                compose.onRoot(useUnmergedTree = true).printToLog("COMPOSE_TREE")
                val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
                File(evidence, "verify-root.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasText(reply, substring = true)).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(hasText(reply, substring = true)).assertIsDisplayed()
            }
            else -> error("unknown stage")
        }
    }
}
