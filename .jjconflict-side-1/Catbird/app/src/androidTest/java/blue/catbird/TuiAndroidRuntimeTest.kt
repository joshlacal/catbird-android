package blue.catbird

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AuthState
import blue.catbird.mls.RequestConsent
import blue.catbird.mls.RequestPreview
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Android (recipient, `bob`) half of the `tui-android` runtime row. The sender is
 * the actual catmos TUI process with its own store; this app holds only bob's
 * session. Each stage is a separate instrumentation process:
 *  - `enable`:    bob publishes request delivery, then the app exits (offline recipient).
 *  - `recipient`: TUI is not running. A full sync runs (list discovery is recorded),
 *                 then the encrypted-request notification intent opens the real
 *                 conversation screen: exact introduction, no composer, Accept is
 *                 tapped, and a reply is typed and sent.
 *  - `restart`:   fresh process; the conversation screen shows introduction and
 *                 reply exactly once each.
 * Arguments: `stage`, `senderDid`, `introduction`, `reply`, `conversationId` (recipient).
 */
@RunWith(AndroidJUnit4::class)
class TuiAndroidRuntimeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val evidence get() = File(context.filesDir, "t17-tui-android").apply { mkdirs() }

    private fun arg(name: String): String = requireNotNull(args.getString(name)) { "missing -e $name" }

    private fun shoot(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(evidence, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Exactly the intent a tapped encrypted-request notification carries (DeepLinkHandler → requestHint). */
    private fun launchConversation(cid: String, requestPushFor: String? = null): ActivityScenario<MainActivity> =
        ActivityScenario.launch(
            android.content.Intent(context, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("conversationId", cid)
                .apply {
                    requestPushFor?.let { did ->
                        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(did.toByteArray())
                            .joinToString("") { "%02x".format(it) }
                        putExtra(blue.catbird.services.notifications.EncryptedRequestPush.ACCOUNT_EXTRA, hash)
                    }
                },
        )
    private fun waitForText(text: String, timeoutMs: Long = 90_000) = try {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    } catch (timeout: Throwable) {
        runCatching { shoot("failure-${text.take(12).filter(Char::isLetterOrDigit)}.png") }
        runCatching { File(evidence, "failure-semantics.txt").writeText(compose.onRoot(useUnmergedTree = true).printToString()) }
        throw timeout
    }

    @Test fun stage() {
        check(BuildConfig.DEBUG && (BuildConfig.APPLICATION_ID == "blue.catbird.requestst10" || BuildConfig.APPLICATION_ID == "blue.catbird.debug"))
        blue.catbird.data.settings.SettingsRepository(context).onboardingCompleted = true
        val manifest = Json.parseToJsonElement(File(context.filesDir, "request-fixture/transport.json").readText())
            .jsonObject.getValue("manifest").jsonObject
        check(manifest.getValue("fixtureOnly").jsonPrimitive.boolean)
        val bob = manifest.getValue("accounts").jsonArray.map { it.jsonObject }
            .single { it.getValue("label").jsonPrimitive.content == "bob" }.getValue("did").jsonPrimitive.content
        val sender = arg("senderDid")
        require(sender != bob && sender.endsWith(".request-fixture.catbird.blue"))
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        fun io(block: suspend () -> Unit) = runBlocking(Dispatchers.IO) { withTimeout(600_000) { block() } }
        suspend fun activate() {
            val session = Json.parseToJsonElement(File(context.filesDir, "request-fixture/sessions.json").readText())
                .jsonObject.getValue("accounts").jsonArray.map { it.jsonObject }
                .single { it.getValue("did").jsonPrimitive.content == bob }.getValue("session").jsonPrimitive.content
            entry.gatewayStore().saveSession(bob, session)
            entry.accounts().refresh()
            entry.auth().switchAccount(bob).getOrThrow()
            assertEquals(AuthState.Authenticated(bob), entry.auth().authState.value)
            entry.mls().ensureContext(bob)
            entry.binding().bind(bob)
        }
        when (arg("stage")) {
            "enable" -> io {
                val session = Json.parseToJsonElement(File(context.filesDir, "request-fixture/sessions.json").readText())
                    .jsonObject.getValue("accounts").jsonArray.map { it.jsonObject }
                    .single { it.getValue("did").jsonPrimitive.content == bob }.getValue("session").jsonPrimitive.content
                entry.gatewayStore().saveSession(bob, session)
                entry.accounts().refresh()
                activate()
                entry.requests().setDeliveryEnabled(true, bob)
                assertEquals(true, entry.requests().deliveryEnabled(bob))
                File(evidence, "enabled.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("recipient", bob); put("deliveryEnabled", true)
                }.toString())
            }
            "recipient" -> {
                val introduction = arg("introduction")
                val reply = arg("reply")
                // The push payload's conversation id (the fixture has no FCM): taken from the sender.
                val cid = arg("conversationId")
                var firstPassCount = -1
                var discoveredBySync = -1
                var attempts = 0
                val started = System.currentTimeMillis()
                io {
                    activate()
                    // Product list discovery exactly as MLSSyncEngine runs it: sync, then hydrate.
                    // No explicit refresh(cid). A sync already in flight makes sync() return at
                    // once, so the pass repeats (bounded) and the first-pass result is recorded too.
                    fun pending(views: List<blue.catbird.mls.DirectRequestView>) =
                        views.count { it.consent == RequestConsent.INCOMING_PENDING && it.conversationId == cid }
                    while (attempts < 60) {
                        attempts++
                        entry.mls().getClientBridge().sync(true)
                        discoveredBySync = pending(entry.requests().hydrate(bob))
                        if (firstPassCount < 0) firstPassCount = discoveredBySync
                        if (discoveredBySync == 1) break
                        kotlinx.coroutines.delay(1_000)
                    }
                    File(evidence, "discovery.json").writeText(buildJsonObject {
                        put("fixtureOnly", true); put("conversationId", cid)
                        put("incomingPendingAfterFirstSyncHydrate", firstPassCount)
                        put("incomingPendingAfterSyncHydrate", discoveredBySync)
                        put("syncHydratePasses", attempts)
                        put("elapsedMs", System.currentTimeMillis() - started)
                    }.toString())
                }
                // Notification tap: the screen itself refreshes the protected preview (requestHint).
                launchConversation(cid, requestPushFor = bob).use {
                    waitForText(introduction)
                    compose.onNodeWithTag("encrypted-request-introduction").assertTextEquals(introduction)
                    compose.onNodeWithText("Encrypted message request").assertIsDisplayed()
                    // No composer before consent: no editable field, no Send control.
                    compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
                    compose.onAllNodesWithContentDescription("Send").assertCountEquals(0)
                    shoot("pre-accept.png")
                    compose.waitUntil(30_000) {
                        compose.onAllNodes(hasTestTag("accept-encrypted-request") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithTag("accept-encrypted-request").performClick()
                    compose.waitUntil(90_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                    compose.onNode(hasSetTextAction()).performTextInput(reply)
                    compose.onNodeWithContentDescription("Send").performClick()
                    waitForText(reply)
                    compose.onNode(hasText(reply, substring = true) and !hasSetTextAction()).assertIsDisplayed()
                    shoot("post-accept-reply.png")
                }
                var observed = emptyList<String>()
                io {
                    assertEquals(RequestConsent.ACCEPTED, entry.requests().refresh(cid, bob).consent)
                    assertTrue(entry.requests().ordinarySendAllowed(cid, bob))
                    observed = entry.mls().getClientBridge().messages(cid, 100, null).map { it.content }
                    assertEquals("introduction exactly once", 1, observed.count { it == introduction })
                    assertEquals("reply exactly once", 1, observed.count { it == reply })
                }
                File(evidence, "recipient.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("recipient", bob); put("sender", sender); put("conversationId", cid)
                    put("previewBeforeConsent", true); put("composerAbsentBeforeConsent", true)
                    put("entry", "encrypted-request notification intent (requestHint)")
                    put("incomingPendingAfterSyncHydrate", discoveredBySync)
                    put("acceptedViaUi", true); put("consent", "ACCEPTED")
                    put("introductionCount", observed.count { it == introduction })
                    put("replyCount", observed.count { it == reply })
                }.toString())
            }
            "decline" -> {
                val introduction = arg("introduction")
                val cid = arg("conversationId")
                io { activate() }
                launchConversation(cid, requestPushFor = bob).use {
                    waitForText(introduction)
                    compose.onNodeWithTag("encrypted-request-introduction").assertTextEquals(introduction)
                    compose.onNodeWithText("Encrypted message request").assertIsDisplayed()
                    shoot("pre-decline.png")
                    compose.waitUntil(30_000) {
                        compose.onAllNodes(hasTestTag("close-encrypted-request") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithTag("close-encrypted-request").performClick()
                    compose.waitUntil(30_000) {
                        compose.onAllNodes(hasTestTag("close-encrypted-request")).fetchSemanticsNodes().isEmpty()
                    }
                    shoot("post-decline.png")
                }
                io {
                    assertEquals(RequestConsent.CLOSED, entry.requests().refresh(cid, bob).consent)
                    assertFalse(entry.requests().ordinarySendAllowed(cid, bob))
                }
                File(evidence, "declined.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("recipient", bob); put("sender", sender); put("conversationId", cid)
                    put("consent", "CLOSED"); put("ordinarySendAllowed", false); put("declinedViaUi", true)
                }.toString())
            }
            "restart" -> {
                val introduction = arg("introduction")
                val reply = arg("reply")
                val cid = Json.parseToJsonElement(File(evidence, "recipient.json").readText())
                    .jsonObject.getValue("conversationId").jsonPrimitive.content
                io { activate() }
                launchConversation(cid).use {
                    waitForText(reply)
                    // onNode fails on zero OR multiple matches: each appears exactly once.
                    compose.onNode(hasText(introduction, substring = true)).assertIsDisplayed()
                    compose.onNode(hasText(reply, substring = true)).assertIsDisplayed()
                    shoot("restart-rendered.png")
                    // Accepted request: the composer returns once the async policy refresh loads.
                    compose.waitUntil(60_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
                    compose.onAllNodesWithContentDescription("Send").assertCountEquals(1)
                    shoot("restart-composer.png")
                }
                File(evidence, "restart.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("conversationId", cid); put("introductionOnce", true); put("replyOnce", true)
                }.toString())
            }
            else -> error("unknown stage")
        }
    }
}
