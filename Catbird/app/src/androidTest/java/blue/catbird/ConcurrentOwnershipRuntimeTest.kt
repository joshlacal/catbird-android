package blue.catbird

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AuthState
import blue.catbird.mls.DirectRequestOutcome
import blue.catbird.mls.RequestConsent
import blue.catbird.mls.RequestPreview
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch

/**
 * C36 (Android): real concurrent owners of one installed-app MLS store.
 *
 * `race` stage — in one process, against the live gateway and packaged JNI:
 * two independent callers publish the SAME protected draft while a third
 * owner (the background sync path) mutates the same per-DID crypto store.
 * Exactly one publication may exist; any losing caller sees the same durable
 * outcome or a typed "already has an outcome" refusal, never a second request.
 *
 * `restart` stage — a fresh instrumentation process reopens the store; core
 * ownership hydration (duplicate owners fail closed) must accept it, the draft
 * cannot be re-sent, and the recipient accepts to release the request.
 */
@RunWith(AndroidJUnit4::class)
class ConcurrentOwnershipRuntimeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val evidence get() = File(context.filesDir, "t17-c36").apply { mkdirs() }

    @Test fun stage() {
        check(BuildConfig.DEBUG && BuildConfig.REQUEST_FIXTURE_ENABLED && BuildConfig.APPLICATION_ID == "blue.catbird.requestst10")
        blue.catbird.data.settings.SettingsRepository(context).onboardingCompleted = true
        val manifest = Json.parseToJsonElement(File(context.filesDir, "request-fixture/transport.json").readText())
            .jsonObject.getValue("manifest").jsonObject
        check(manifest.getValue("fixtureOnly").jsonPrimitive.boolean)
        val dids = manifest.getValue("accounts").jsonArray.map { it.jsonObject }
            .associate { it.getValue("label").jsonPrimitive.content to it.getValue("did").jsonPrimitive.content }
        val alice = requireNotNull(dids["alice"])
        val bob = requireNotNull(dids["bob"])
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        fun io(block: suspend () -> Unit) = runBlocking(Dispatchers.IO) { withTimeout(600_000) { block() } }
        suspend fun activate(did: String) {
            entry.auth().switchAccount(did).getOrThrow()
            assertEquals(AuthState.Authenticated(did), entry.auth().authState.value)
            entry.mls().ensureContext(did)
            entry.binding().bind(did)
        }
        when (requireNotNull(args.getString("stage"))) {
            "race" -> io {
                val sessions = Json.parseToJsonElement(File(context.filesDir, "request-fixture/sessions.json").readText())
                    .jsonObject.getValue("accounts").jsonArray.map { it.jsonObject }
                sessions.forEach { entry.gatewayStore().saveSession(it.getValue("did").jsonPrimitive.content, it.getValue("session").jsonPrimitive.content) }
                entry.accounts().refresh()
                activate(bob)
                entry.requests().setDeliveryEnabled(true, bob)
                activate(alice)
                val introduction = "C36 concurrent-owner introduction ${UUID.randomUUID()}"
                val draft = entry.requests().createDraft(bob, expectedOwner = alice)
                entry.requests().editDraft(draft.draftID, introduction, alice)

                // Three owners released together: two publishers of the same draft
                // and the background sync path over the same crypto store.
                val gate = CountDownLatch(1)
                val outcomes = raceOwners(gate, draft.draftID, alice, entry)

                val sent = outcomes.mapNotNull { it.getOrNull() as? DirectRequestOutcome.RequestSent }
                val other = outcomes.filter { r -> r.isSuccess && r.getOrNull() !is DirectRequestOutcome.RequestSent && r.getOrNull() !is Unit }
                assertTrue("At least one publisher must observe the publication", sent.isNotEmpty())
                assertEquals("Concurrent publishers must converge on ONE request", 1, sent.map { it.requestId }.toSet().size)
                assertTrue("No non-sent terminal outcome may appear: $other", other.isEmpty())
                val refusals = outcomes.mapNotNull { it.exceptionOrNull() }
                refusals.forEach { e ->
                    assertTrue("Losing owner must be a typed single-outcome refusal, got $e",
                        e is IllegalStateException && e.message?.contains("already has an outcome") == true)
                }
                val winner = sent.first()
                val stored = requireNotNull(entry.requests().draft(draft.draftID, alice))
                assertEquals("sent", stored.phase)
                assertEquals(winner.requestId, stored.requestID)

                activate(bob)
                // A full recipient sync must survive a server conversation new to
                // this device (the pending request) before any preview refresh.
                entry.mls().getClientBridge().sync(true)
                val preview = entry.requests().refresh(winner.conversationId, bob)
                // Fresh fixture account: the only incoming request must be ours.
                val incoming = entry.requests().hydrate(bob).filter { it.consent == RequestConsent.INCOMING_PENDING }
                assertEquals("Recipient store holds exactly one pending request", 1, incoming.size)
                assertEquals(winner.conversationId, incoming.single().conversationId)
                assertEquals(RequestConsent.INCOMING_PENDING, preview.consent)
                assertEquals(introduction, (preview.preview as RequestPreview.Ready).text)
                assertEquals(winner.messageId, preview.firstMessageId)

                File(evidence, "race.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("draftId", draft.draftID)
                    put("requestId", winner.requestId); put("conversationId", winner.conversationId)
                    put("messageId", winner.messageId); put("introduction", introduction)
                    put("publishers", 2); put("syncOwners", 1)
                    put("requestSentCount", sent.size); put("distinctRequestIds", sent.map { it.requestId }.toSet().size)
                    put("typedRefusals", refusals.size)
                    put("syncOwnerCompleted", outcomes.count { it.getOrNull() is Unit })
                    put("recipientPendingRequests", incoming.size)
                }.toString())
            }
            "restart" -> io {
                val race = Json.parseToJsonElement(File(evidence, "race.json").readText()).jsonObject
                val draftId = race.getValue("draftId").jsonPrimitive.content
                val requestId = race.getValue("requestId").jsonPrimitive.content
                val cid = race.getValue("conversationId").jsonPrimitive.content
                // Reopen in a new process: ensureContext runs core ownership hydration,
                // which rejects duplicate or foreign journal owners.
                activate(alice)
                val stored = requireNotNull(entry.requests().draft(draftId, alice))
                assertEquals("sent", stored.phase)
                assertEquals(requestId, stored.requestID)
                val resend = runCatching { entry.requests().send(draftId, alice) }
                assertTrue("Re-send after restart must be refused, got $resend",
                    resend.exceptionOrNull()?.message?.contains("already has an outcome") == true)
                activate(bob)
                val accepted = entry.requests().accept(cid, bob)
                assertEquals(RequestConsent.ACCEPTED, accepted.consent)
                File(evidence, "restart.json").writeText(buildJsonObject {
                    put("fixtureOnly", true); put("conversationId", cid); put("requestId", requestId)
                    put("draftPhaseAfterRestart", stored.phase); put("resendRefused", true)
                    put("releasedBy", "recipient accept"); put("consent", accepted.consent.name)
                }.toString())
            }
            else -> error("unknown stage")
        }
    }

    /** Starts three owners on separate IO threads, releases them together, returns every outcome. */
    private suspend fun raceOwners(
        gate: CountDownLatch,
        draftId: String,
        owner: String,
        entry: EncryptedRequestRuntimeEntryPoint,
    ): List<Result<Any?>> = kotlinx.coroutines.coroutineScope {
        fun start(block: suspend () -> Any?) = async(Dispatchers.IO, start = CoroutineStart.DEFAULT) {
            gate.await()
            runCatching { block() }
        }
        val owners = listOf(
            start { entry.requests().send(draftId, owner) },
            start { entry.requests().send(draftId, owner) },
            start { repeat(3) { entry.mls().getClientBridge().sync(true) }; Unit },
        )
        gate.countDown()
        owners.awaitAll()
    }
}
