package blue.catbird

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.MlsSdkManagerEntryPoint
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.LiveValidationEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URI

/**
 * One phase per invocation so a second mobile client can act between phases. The host writes
 * the synthetic session to app-private storage on the disposable emulator; it never goes in
 * instrumentation arguments, screenshots or result files.
 */
@RunWith(AndroidJUnit4::class)
class FederatedChatFixtureTest {
    @Test
    fun signedInChat() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("chatFixturePhase")
        assumeTrue("Requires an isolated mobile qualification fixture", phase != null)
        val gatewayHost = URI(BuildConfig.CATBIRD_GATEWAY_URL).host
        val deliveryHost = URI(BuildConfig.CATBIRD_HOME_DS_URL).host
        check(BuildConfig.DEBUG && gatewayHost.endsWith(".request-fixture.catbird.blue") &&
            deliveryHost.endsWith(".request-fixture.catbird.blue") && deliveryHost != gatewayHost)
        val input = File(context.filesDir, "chat-fixture-session.json")
        val fixture = JSONObject(input.readText())
        check(input.delete())
        val did = fixture.getString("did")
        val session = fixture.getString("session")
        val store = AndroidGatewaySessionStore(context)
        store.saveSession(did, session)
        store.setCurrentDid(did)
        SessionManager(context).saveGatewaySession(did, session, fixture.optString("handle"))
        SettingsRepository(context).mlsChatEnabled = true

        val auth = EntryPointAccessors.fromApplication(context, LiveValidationEntryPoint::class.java).authRepository()
        auth.restoreSession()
        assertEquals(AuthState.Authenticated(did), auth.authState.value)
        val manager = EntryPointAccessors.fromApplication(context, MlsSdkManagerEntryPoint::class.java).mlsSdkManager()
        assertTrue(manager.spacesStatusFlow.value.eligible)
        val client = checkNotNull(manager.clientOrNull())
        val result = JSONObject().put("phase", phase).put("account", did)
        val conversation = args.getString("conversation")
        when (phase) {
            "signin" -> result.put("eligible", manager.spacesStatusFlow.value.eligible)
            "enroll" -> {
                assertTrue(manager.enableLabyrinthBackup().backupEnabled)
                result.put("device", checkNotNull(manager.peekCurrentDeviceId(did)))
            }
            "generate-code" -> {
                val code = checkNotNull(manager.setupRecoveryCode())
                val notice = checkNotNull(manager.pendingRecoveryNoticeFlow.value)
                check(notice.canAcknowledge && notice.replacementRecoveryCode == code)
                assertEquals(did, notice.accountDid)
                result.put("generation", notice.generation.toString())
            }
            "switch-receipt" -> {
                val alternate = fixture.getJSONObject("alternate")
                val otherDid = alternate.getString("did")
                check(otherDid != did && otherDid.endsWith(".request-fixture.catbird.blue"))
                manager.refreshLabyrinthStatus()
                val before = checkNotNull(manager.pendingRecoveryNoticeFlow.value)
                check(before.canAcknowledge && before.accountDid == did)
                assertEquals(args.getString("generation"), before.generation.toString())

                store.saveSession(otherDid, alternate.getString("session"))
                auth.switchAccount(otherDid).getOrThrow()
                assertEquals(AuthState.Authenticated(otherDid), auth.authState.value)
                manager.refreshLabyrinthStatus()
                check(manager.pendingRecoveryNoticeFlow.value?.accountDid != did)

                auth.switchAccount(did).getOrThrow()
                assertEquals(AuthState.Authenticated(did), auth.authState.value)
                manager.refreshLabyrinthStatus()
                val restored = checkNotNull(manager.pendingRecoveryNoticeFlow.value)
                check(restored == before && restored.canAcknowledge)
                result.put("switchedTo", otherDid).put("generation", restored.generation.toString())
            }
            "recipient-key" -> {
                FixtureRecoveryHandoff.createRecipient(context.filesDir)
                result.put("device", checkNotNull(manager.peekCurrentDeviceId(did)))
            }
            "wrap-code" -> {
                manager.refreshLabyrinthStatus()
                val notice = checkNotNull(manager.pendingRecoveryNoticeFlow.value)
                check(notice.canAcknowledge && notice.accountDid == did)
                assertEquals(args.getString("generation"), notice.generation.toString())
                FixtureRecoveryHandoff.wrap(context.filesDir, checkNotNull(notice.replacementRecoveryCode))
                result.put("generation", notice.generation.toString())
            }
            "restore-code" -> {
                val code = FixtureRecoveryHandoff.unwrap(context.filesDir)
                val status = manager.restoreWithRecoveryCode(code, did)
                check(status.backupEnabled && status.hasRecoveryCode)
                result.put("device", checkNotNull(manager.peekCurrentDeviceId(did)))
                    .put("pendingApproval", manager.isDevicePendingApproval())
            }
            "ack-code" -> {
                manager.refreshLabyrinthStatus()
                val notice = checkNotNull(manager.pendingRecoveryNoticeFlow.value)
                check(notice.canAcknowledge)
                assertEquals(did, notice.accountDid)
                assertEquals(args.getString("generation"), notice.generation.toString())
                val status = manager.acknowledgeRecoveryAttention(notice)
                check(!status.recoveryNeedsAttention && manager.pendingRecoveryNoticeFlow.value == null)
                result.put("generation", status.recoveryGeneration.toString())
            }
            "list-recovery-methods" -> {
                manager.refreshLabyrinthStatus()
                val status = client.labyrinthStatus()
                val methods = JSONArray()
                for (method in manager.listRecoveryMethods()) {
                    methods.put(
                        JSONObject()
                            .put("vdeviceIdHex", method.vdeviceId.joinToString("") { "%02x".format(it) })
                            .put("mechanism", method.mechanism)
                            .put("deviceKeyHex", method.deviceKey.joinToString("") { "%02x".format(it) })
                            .put("createdAtMs", method.createdAtMs.toLong())
                            .put("staleNow", method.staleNow)
                            .put("revoked", method.revoked),
                    )
                }
                result.put("epochSeq", status.epochSeq.toLong())
                    .put("hasRecoveryCode", status.hasRecoveryCode)
                    .put("recoveryNeedsAttention", status.recoveryNeedsAttention)
                    .put("generation", status.recoveryGeneration.toString())
                    .put("methods", methods)
            }
            "remove-recovery-method" -> {
                val targetHex = checkNotNull(args.getString("vdeviceIdHex")).trim().lowercase()
                val gateway = EntryPointAccessors.fromApplication(
                    context,
                    LiveValidationEntryPoint::class.java,
                ).deviceManagementGateway()
                val beforeMethods = gateway.listRecoveryMethods().getOrThrow()
                assertTrue(
                    "Target recovery method must exist before removal",
                    beforeMethods.any { it.vdeviceIdHex == targetHex && !it.revoked },
                )
                val epochBefore = client.labyrinthStatus().epochSeq
                gateway.removeRecoveryMethod(targetHex).getOrThrow()
                val afterStatus = client.labyrinthStatus()
                assertTrue(
                    "Mailbox epoch must advance on recovery method removal",
                    afterStatus.epochSeq > epochBefore,
                )
                val afterMethods = gateway.listRecoveryMethods().getOrThrow()
                check(afterMethods.none { it.vdeviceIdHex == targetHex }) {
                    "Removed recovery method still appeared in verified active methods"
                }
                val remaining = JSONArray()
                for (method in afterMethods) {
                    remaining.put(
                        JSONObject()
                            .put("vdeviceIdHex", method.vdeviceIdHex)
                            .put("mechanism", method.mechanism)
                            .put("revoked", method.revoked),
                    )
                }
                result.put("removedVdeviceIdHex", targetHex)
                    .put("epochBefore", epochBefore.toLong())
                    .put("epochAfter", afterStatus.epochSeq.toLong())
                    .put("hasRecoveryCode", afterStatus.hasRecoveryCode)
                    .put("recoveryNeedsAttention", afterStatus.recoveryNeedsAttention)
                    .put("generation", afterStatus.recoveryGeneration.toString())
                    .put("remainingMethods", remaining)
            }
            "create" -> {
                val group = manager.createConversation(listOf(checkNotNull(args.getString("peer"))))
                result.put("conversation", group.conversationID)
            }
            "accept" -> {
                manager.sync()
                val requestedGroup = checkNotNull(conversation)
                val request = manager.requestsFlow.value.singleOrNull { it.conversationId == requestedGroup }
                if (request != null) {
                    assertEquals(requestedGroup, manager.acceptRequest(request.requestId)?.conversationID)
                }
                assertEquals(requestedGroup, manager.getConversationSnapshot(requestedGroup)?.conversationID)
                assertTrue(client.listMembers(requestedGroup).contains(did))
                result.put("conversation", requestedGroup).put("acceptedRequest", request != null)
            }
            "send" -> {
                val group = checkNotNull(conversation)
                val text = checkNotNull(args.getString("text"))
                val row = manager.sendTextMessage(group, text)
                assertEquals(did, row.senderDID)
                result.put("conversation", group).put("message", row.messageID)
                    .put("sender", row.senderDID).put("text", text)
            }
            "receive" -> {
                manager.sync()
                val group = checkNotNull(conversation)
                manager.refreshStateFromSdk(group)
                val id = checkNotNull(args.getString("message"))
                val row = manager.peekMessagesSnapshot(group).single { it.messageID == id }
                assertEquals(did, row.currentUserDID)
                val text = JSONObject(checkNotNull(row.plaintext)).getString("text")
                assertEquals(checkNotNull(args.getString("text")), text)
                assertEquals(checkNotNull(args.getString("peer")), row.senderDID)
                result.put("conversation", group).put("message", row.messageID)
                    .put("sender", row.senderDID).put("text", text)
            }
            "read-policy" -> {
                client.sync()
                val enabled = client.historyBackupEnabled(checkNotNull(conversation))
                assertEquals(checkNotNull(args.getString("enabled")).toBooleanStrict(), enabled)
                result.put("enabled", enabled)
            }
            "set-policy" -> {
                val enabled = checkNotNull(args.getString("enabled")).toBooleanStrict()
                client.setHistoryBackupEnabled(checkNotNull(conversation), enabled)
                assertEquals(enabled, client.historyBackupEnabled(conversation))
            }
            "open-terminal-removal" -> result.put("observed", verifyOpenMessageRemoval(
                context, manager, client, did, checkNotNull(conversation),
                checkNotNull(args.getString("message")), checkNotNull(args.getString("keptMessage")),
                checkNotNull(args.getString("text")), checkNotNull(args.getString("guardText")),
            ))
            "approve-device" -> {
                val target = checkNotNull(args.getString("device"))
                fun status() = manager.fetchOwnDeviceInventory().single { it.deviceId == target }.status
                assertEquals(blue.catbird.mls.OwnDeviceLifecycleState.PENDING_APPROVAL, status())
                manager.approveDevice(target)
                assertEquals(blue.catbird.mls.OwnDeviceLifecycleState.ACTIVE, status())
                result.put("approved", target)
            }
            "sync" -> result.put("applied", manager.sync().toLong())
            "flush-backup" -> result.put("flushed", manager.flushLabyrinthQueue().toLong())
            "restored-history", "read-stored-history" -> {
                val group = checkNotNull(conversation)
                val kept = checkNotNull(args.getString("keptMessage"))
                val excluded = checkNotNull(args.getString("noBackupMessage"))
                check(kept != excluded)
                if (phase == "restored-history") {
                    val imported = manager.restoreConversationFromOwnerMailbox(group)
                    val verified = manager.verifyAndReindexHistory(group)
                    result.put("imported", imported.toLong()).put("verified", verified.toLong())
                }
                val restored = client.listMessages(group, null, 100u).map { it.messageId }
                assertTrue("The backup-eligible message must restore", kept in restored)
                check(excluded !in restored) { "A noBackup message appeared in recovered history" }
                result.put("conversation", group).put("kept", kept).put("excluded", excluded)
            }
            "delete" -> manager.deleteAccountDataForAccount(did)
            else -> error("Unknown chat fixture phase")
        }
        File(context.filesDir, "chat-fixture-result.json").writeText(result.toString())
        Unit
    }
}
