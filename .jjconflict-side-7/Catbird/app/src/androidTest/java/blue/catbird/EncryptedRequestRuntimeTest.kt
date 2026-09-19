package blue.catbird

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.*
import blue.catbird.di.DatabaseProvider
import blue.catbird.mls.*
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@EntryPoint
@InstallIn(SingletonComponent::class)
interface EncryptedRequestRuntimeEntryPoint {
    fun gatewayStore(): AndroidGatewaySessionStore
    fun accounts(): AccountManager
    fun auth(): AuthRepository
    fun mls(): MLSClient
    fun binding(): CanonicalDeviceAuthBinding
    fun requests(): DirectRequestRepository
    fun messages(): MLSMessageProcessor
    fun databases(): DatabaseProvider
}

/** Opt-in real HTTPS gateway + installed app + packaged JNI. Never uses production credentials. */
@RunWith(AndroidJUnit4::class)
class EncryptedRequestRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val evidence get() = File(context.filesDir, "t10-runtime").apply { mkdirs() }
    private val completed = mutableListOf<String>()
    private fun record(stage: String) {
        completed += stage
        File(evidence, "stages.json").writeText(buildJsonObject {
            put("fixtureOnly", true)
            put("stages", JsonArray(completed.map(::JsonPrimitive)))
        }.toString())
    }

    @Test fun encryptedIntroductionBeforeConsentThenAcceptAndReply() {
        check(BuildConfig.DEBUG && BuildConfig.REQUEST_FIXTURE_ENABLED && BuildConfig.APPLICATION_ID == "blue.catbird.requestst10")
        val config = Json.parseToJsonElement(File(context.filesDir, "request-fixture/transport.json").readText()).jsonObject
        val manifest = config.getValue("manifest").jsonObject
        check(manifest.getValue("fixtureOnly").jsonPrimitive.boolean)
        val publicAccounts = manifest.getValue("accounts").jsonArray.map { it.jsonObject }
        val sessions = Json.parseToJsonElement(File(context.filesDir, "request-fixture/sessions.json").readText()).jsonObject.getValue("accounts").jsonArray.map { it.jsonObject }
        val accountDids = publicAccounts.associate { it.getValue("label").jsonPrimitive.content to it.getValue("did").jsonPrimitive.content }
        val alice = requireNotNull(accountDids["alice"])
        val bob = requireNotNull(accountDids["bob"])
        require(alice != bob && listOf(alice, bob).all { it.startsWith("did:web:") && it.endsWith(".request-fixture.catbird.blue") })
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        val introduction = "Android encrypted introduction ${UUID.randomUUID()}"
        val reply = "Android accepted reply ${UUID.randomUUID()}"
        var sent: DirectRequestOutcome.RequestSent? = null
        fun io(block: suspend () -> Unit) = runBlocking(Dispatchers.IO) { withTimeout(600_000) { block() } }
        suspend fun activate(did: String) {
            entry.auth().switchAccount(did).getOrThrow()
            assertEquals(AuthState.Authenticated(did), entry.auth().authState.value)
            assertEquals(did, entry.accounts().currentDid.value)
            entry.mls().ensureContext(did)
            entry.binding().bind(did)
        }
        io {
            sessions.forEach { account ->
                val did = account.getValue("did").jsonPrimitive.content
                require(did in accountDids.values)
                entry.gatewayStore().saveSession(did, account.getValue("session").jsonPrimitive.content)
            }
            entry.accounts().refresh()
            activate(alice)
            entry.requests().setDeliveryEnabled(true, alice)
            assertEquals(true, entry.requests().deliveryEnabled(alice))
            record("alice-authenticated-native-enrolled-request-keys-published")
            activate(bob)
            entry.requests().setDeliveryEnabled(true, bob)
            assertEquals(true, entry.requests().deliveryEnabled(bob))
            record("bob-authenticated-native-enrolled-request-keys-published")
            activate(alice)
            val draft = entry.requests().createDraft(bob, expectedOwner = alice)
            entry.requests().editDraft(draft.draftID, introduction, alice)
            val outcome = entry.requests().send(draft.draftID, alice)
            assertTrue("Publication must be acknowledged, got ${outcome.javaClass.simpleName}", outcome is DirectRequestOutcome.RequestSent)
            sent = outcome as DirectRequestOutcome.RequestSent
            record("atomic-encrypted-introduction-published-while-bob-inactive")
            activate(bob)
            val preview = entry.requests().refresh(sent!!.conversationId, bob)
            assertEquals(RequestConsent.INCOMING_PENDING, preview.consent)
            assertEquals(introduction, (preview.preview as RequestPreview.Ready).text)
            assertFalse(preview.capabilities.canSend)
            assertFalse(preview.capabilities.canEmitReceipts)
            assertEquals(sent!!.messageId, preview.firstMessageId)
            assertFalse(entry.requests().ordinarySendAllowed(sent!!.conversationId, bob))
            record("bob-decrypted-exact-introduction-before-acceptance-with-send-and-receipts-blocked")
        }
        val cid = sent!!.conversationId
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(Intent(activity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("conversationId", cid))
        }
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("encrypted-request-introduction").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("encrypted-request-introduction").assertTextEquals(introduction)
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        capture("live-pending-introduction")
        record("actual-conversation-screen-renders-decrypted-pending-introduction-without-composer")
        compose.onNodeWithTag("accept-encrypted-request").performClick()
        io {
            withTimeout(30_000) {
                while (entry.requests().refresh(cid, bob).consent != RequestConsent.ACCEPTED) delay(500)
            }
            assertTrue(entry.requests().ordinarySendAllowed(cid, bob))
            entry.messages().sendMessageFor(bob, cid, reply)
            record("bob-accepted-via-ui-and-sent-encrypted-reply")
            val rows = entry.databases().getDatabase(bob).messageDao().getMessages(cid).first()
            assertEquals(1, rows.count { it.messageID == sent!!.messageId })
            activate(alice)
            entry.mls().getClientBridge().sync(true)
            val accepted = entry.requests().refresh(cid, alice)
            assertEquals(RequestConsent.ACCEPTED, accepted.consent)
            val messages = entry.mls().getClientBridge().messages(cid, 100, null)
            assertTrue("Sender must decrypt the accepted reply", messages.any { it.content == reply })
            record("alice-decrypted-reply-and-introduction-retained-once")
        }
        capture("live-accepted-conversation")
        File(evidence, "result.json").writeText(buildJsonObject {
            put("fixtureOnly", true); put("passed", true); put("conversationId", cid)
            put("firstMessageId", sent!!.messageId); put("requestId", sent!!.requestId)
            put("introduction", introduction); put("reply", reply)
            put("stages", JsonArray(completed.map(::JsonPrimitive)))
        }.toString())
    }

    private fun capture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(evidence, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
