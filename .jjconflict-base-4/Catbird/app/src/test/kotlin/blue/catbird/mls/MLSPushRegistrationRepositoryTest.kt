package blue.catbird.mls

import android.app.Application
import android.content.Context
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.di.DatabaseProvider
import io.mockk.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MLSPushRegistrationRepositoryTest {
    private val owner = "did:plc:abcdefghijklmnopqrstuvwx"
    private val device = "00112233-4455-4677-8899-aabbccddeeff"
    private val publicKey = ByteArray(32) { it.toByte() }

    private fun acknowledgement(request: ByteArray): ByteArray {
        val body = Json.parseToJsonElement(request.decodeToString()).jsonObject.getValue("registration").jsonObject.getValue("body").jsonObject
        return buildJsonObject {
            put("pushBinding", buildJsonObject {
                put("body", body)
                put("bindingDigest", PushRegistrationTranscript.byteObject(PushRegistrationTranscript.digest(PushRegistrationTranscript.bytes(body))))
            })
            put("device", buildJsonObject {
                put("deviceId", device); put("keyId", deriveCleanChatKeyId(publicKey)); put("authGeneration", 7); put("status", "active")
                put("signaturePublicKey", PushRegistrationTranscript.byteObject(publicKey))
            })
        }.toString().toByteArray()
    }

    @Test fun `unknown retry uses exact persisted bytes and rotation retains old intent until higher acknowledgement`() = runTest {
        val account = MutableStateFlow<String?>(owner)
        val accounts = mockk<AccountManager> { every { currentDid } returns account }
        val sessions = mockk<SessionManager> { every { getSession() } returns mockk { every { did } returns owner } }
        val credentials = mockk<MLSCredentialStore> {
            every { getDeviceUuid(owner) } returns device
            every { getSigningPublicKey(owner) } returns publicKey
            every { deviceAuthGeneration(owner) } returns 7
            every { getDeviceAuthBinding(owner) } returns DeviceAuthBindingStatus(device, 1, "2026-09-19T00:00:00.000Z")
        }
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val databases = mockk<DatabaseProvider> { every { getDatabase(owner) } returns db }
        val platform = mockk<MLSPlatformLayer> {
            every { signCleanChatTranscript(owner, any(), deriveCleanChatKeyId(publicKey)) } returns
                CleanChatSigningAuthorityFfi(publicKey, ByteArray(64), device, 7)
        }
        val appContext = mockk<Context> { every { packageName } returns "blue.catbird" }
        val repository = MLSPushRegistrationRepository(appContext, accounts, sessions, credentials, databases, platform,
            UnconfinedTestDispatcher(testScheduler))
        val requests = mutableListOf<ByteArray>()
        var fail = true
        every { platform.submitPreparedRequest("POST", "blue.catbird.chat.updatePushToken", any(), null) } answers {
            val bytes = arg<ByteArray>(2).copyOf()
            requests += bytes
            if (fail) throw IllegalStateException("response lost")
            FfiGatewayResponse(200u, "application/json", acknowledgement(bytes))
        }
        try {
            assertTrue(runCatching { repository.sync(owner, "first-token") }.isFailure)
            val unknown = requireNotNull(db.pushRegistrationDao().latest(owner, device, "fcm"))
            assertEquals("unknown", unknown.phase)
            assertTrue(runCatching { repository.sync(owner, "first-token") }.isFailure)
            assertArrayEquals(requests[0], requests[1])
            verify(exactly = 1) { platform.signCleanChatTranscript(any(), any(), any()) }
            // Simulate the process dying before its first POST ever reached the server.
            // Retain the exact signed bytes, move the decision clock beyond their freshness window,
            // and construct a fresh repository as a restarted worker would.
            val agedNow = java.time.Instant.parse(Json.parseToJsonElement(unknown.bodyJSON).jsonObject
                .getValue("signedAt").jsonPrimitive.content).plusSeconds(241)
            val restarted = MLSPushRegistrationRepository(appContext, accounts, sessions, credentials, databases,
                platform, UnconfinedTestDispatcher(testScheduler), mockk<PushRegistrationClock> {
                    every { now() } returns agedNow
                })
            run {
                val retryFailure = runCatching { restarted.sync(owner, "first-token") }.exceptionOrNull()
                assertEquals("Expected the preserved transport failure; got $retryFailure", "response lost", retryFailure?.message)
                val replacement = requireNotNull(db.pushRegistrationDao().latest(owner, device, "fcm"))
                assertEquals(2L, replacement.tokenGeneration)
                assertEquals(unknown.registrationID, replacement.registrationID)
                assertEquals(unknown.tokenDigest, replacement.tokenDigest)
                assertNotEquals(unknown.requestJSON, replacement.requestJSON)
                db.openHelper.readableDatabase.query("SELECT phase, requestJSON FROM push_registration_intents WHERE tokenGeneration = 1").use {
                    assertTrue(it.moveToFirst()); assertEquals("unknown", it.getString(0)); assertEquals(unknown.requestJSON, it.getString(1))
                }
                fail = false
                restarted.sync(owner, "first-token")
                assertArrayEquals(requests[2], requests[3])
            }
            repository.sync(owner, "rotated-token")
            val confirmed = requireNotNull(db.pushRegistrationDao().latest(owner, device, "fcm"))
            assertEquals(unknown.registrationID, confirmed.registrationID)
            assertEquals(3L, confirmed.tokenGeneration)
            assertEquals("acknowledged", confirmed.phase)
            db.openHelper.readableDatabase.query("SELECT phase, requestJSON FROM push_registration_intents WHERE tokenGeneration = 1").use {
                assertTrue(it.moveToFirst()); assertEquals("superseded", it.getString(0)); assertEquals(unknown.requestJSON, it.getString(1))
            }
            repository.sync(owner, "rotated-token")
            assertEquals(5, requests.size)
            repository.sync(owner, null, enabled = false)
            val disabled = requireNotNull(db.pushRegistrationDao().latest(owner, device, "fcm"))
            assertEquals(4L, disabled.tokenGeneration)
            assertFalse(disabled.enabled)
            assertFalse(Json.parseToJsonElement(disabled.requestJSON).jsonObject.containsKey("token"))
            assertEquals(PushRegistrationTranscript.hex(PushRegistrationTranscript.digest(byteArrayOf())), disabled.tokenDigest)
        } finally { db.close() }
    }
}
