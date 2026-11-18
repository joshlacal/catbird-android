package blue.catbird

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.MlsSdkManagerEntryPoint
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.LiveValidationEntryPoint
import blue.catbird.mls.MlsSdkManager
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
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
        val fixture = JSONObject(File(context.filesDir, "chat-fixture-session.json").readText())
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
            "enroll" -> {
                val enrolled = client.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
                assertEquals(did, enrolled.accountDid)
                result.put("device", enrolled.deviceId)
            }
            "create" -> {
                val group = manager.createConversation(listOf(checkNotNull(args.getString("peer"))))
                result.put("conversation", group.conversationID)
            }
            "accept" -> {
                client.sync()
                val request = client.listRequests(null).single { it.conversationId == conversation }
                checkNotNull(manager.acceptRequest(request.requestId))
            }
            "send" -> {
                val row = manager.sendTextMessage(checkNotNull(conversation), checkNotNull(args.getString("text")))
                result.put("message", row.messageID)
            }
            "receive" -> {
                client.sync()
                val id = checkNotNull(args.getString("message"))
                val row = client.listMessages(checkNotNull(conversation), null, 100u).single { it.messageId == id }
                assertEquals(args.getString("text"), JSONObject(row.plaintextJson).getString("text"))
                result.put("message", row.messageId)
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
            "delete" -> manager.deleteAccountDataForAccount(did)
            else -> error("Unknown chat fixture phase")
        }
        File(context.filesDir, "chat-fixture-result.json").writeText(result.toString())
        Unit
    }
}
