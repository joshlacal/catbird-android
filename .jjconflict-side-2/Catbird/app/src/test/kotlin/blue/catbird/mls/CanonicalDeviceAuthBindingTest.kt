package blue.catbird.mls

import android.app.Application
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesOutput
import blue.catbird.petrel.generated.BlueCatbirdChatDefsOwnDeviceView
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDeviceView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsDeviceStatus
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CanonicalDeviceAuthBindingTest {
    private val owner = "did:plc:alice"
    private val device = "11111111-1111-4111-8111-111111111111"
    private val publicKey = ByteArray(32) { (it + 1).toByte() }
    private val time = ATProtocolDate("2026-09-19T12:00:00.000Z")
    private fun record() = BlueCatbirdChatDefsDeviceView(device, deriveCleanChatKeyId(publicKey), Bytes(publicKey), 7,
        BlueCatbirdChatDefsDefsDeviceStatus.value_active, time, time, 1, 0)

    @Test fun `registry must exactly bind native key device status and server generation`() {
        validateCanonicalDeviceAuthority(record(), device, publicKey)
        listOf(
            record().copy(deviceId = "22222222-2222-4222-8222-222222222222"),
            record().copy(keyId = "wrong"),
            record().copy(signaturePublicKey = Bytes(ByteArray(32))),
            record().copy(authGeneration = 0),
            record().copy(status = BlueCatbirdChatDefsDefsDeviceStatus.value_revoked),
        ).forEach { candidate ->
            assertThrows(IllegalArgumentException::class.java) { validateCanonicalDeviceAuthority(candidate, device, publicKey) }
        }
    }

    @Test fun `canonical receipt persists server generation without incrementing it across restart`() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("canonical-binding", 0)
        val store = MLSCredentialStore { prefs }
        store.storeOrchestratorDeviceId(owner, device)
        store.storeCanonicalBinding(owner, device, publicKey, 7, time.value)
        val restarted = MLSCredentialStore { prefs }
        restarted.storeCanonicalBinding(owner, device, publicKey, 7, time.value)
        assertEquals(7L, restarted.deviceAuthGeneration(owner))
        assertArrayEquals(publicKey, restarted.getSigningPublicKey(owner))
        assertEquals(device, restarted.getDeviceAuthBinding(owner)?.deviceId)
        assertThrows(IllegalStateException::class.java) {
            restarted.storeCanonicalBinding(owner, "22222222-2222-4222-8222-222222222222", publicKey, 8, time.value)
        }
        assertEquals(7L, restarted.deviceAuthGeneration(owner))
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `paused registry fetch cannot install binding after same DID strategy replacement`() = runTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("paused-binding", 0)
        val store = MLSCredentialStore { prefs }
        store.storeOrchestratorDeviceId(owner, device)
        store.storeMlsDid(owner, "$owner#$device")
        val orchestrator = mockk<OrchestratorBridge> { every { ensureDeviceRegistered() } returns "$owner#$device" }
        val native = mockk<MlsContext> { every { identityPublicKey("$owner#$device") } returns publicKey }
        var strategy = Any()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val operation = testMlsAccountOperation(owner, orchestrator = orchestrator, context = native)
        val binder = CanonicalDeviceAuthBinding({ operation }, store,
            sessionSnapshot = { CanonicalGatewaySession(strategy, "same-session-value") },
            fetchDevices = { _, _ -> entered.complete(Unit); resume.await()
                BlueCatbirdChatGetOwnDevicesOutput(listOf(BlueCatbirdChatDefsOwnDeviceView(record())), null, false, time)
            })
        val result = async(UnconfinedTestDispatcher(testScheduler)) { runCatching { binder.bind(owner) } }
        entered.await()
        strategy = Any()
        resume.complete(Unit)
        assertTrue(result.await().isFailure)
        assertNull(store.getDeviceAuthBinding(owner))
        assertNull(store.getSigningPublicKey(owner))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `paused registry fetch cannot install binding after same DID native generation replacement`() = runTest {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("paused-runtime-binding", 0)
        val store = MLSCredentialStore { prefs }
        store.storeOrchestratorDeviceId(owner, device)
        store.storeMlsDid(owner, "$owner#$device")
        val orchestrator = mockk<OrchestratorBridge> { every { ensureDeviceRegistered() } returns "$owner#$device" }
        val native = mockk<MlsContext> { every { identityPublicKey("$owner#$device") } returns publicKey }
        var generation = 1
        val operation = testMlsAccountOperation(owner, orchestrator = orchestrator, context = native) { check(generation == 1) }
        val strategy = Any()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val binder = CanonicalDeviceAuthBinding({ operation }, store,
            sessionSnapshot = { CanonicalGatewaySession(strategy, "session") },
            fetchDevices = { _, _ -> entered.complete(Unit); resume.await()
                BlueCatbirdChatGetOwnDevicesOutput(listOf(BlueCatbirdChatDefsOwnDeviceView(record())), null, false, time)
            })
        val result = async(UnconfinedTestDispatcher(testScheduler)) { runCatching { binder.bind(owner) } }
        entered.await()
        generation++
        resume.complete(Unit)
        assertTrue(result.await().isFailure)
        assertNull(store.getDeviceAuthBinding(owner))
        assertNull(store.getSigningPublicKey(owner))
    }

    @Test fun `fresh native enrollment uses its exact actor device and rejects substituted custody`() {
        val body = """{"signedRequest":{"body":{"actorDid":"$owner","deviceId":"$device"},"signature":"native-owned"}}""".toByteArray()
        assertEquals(device, preparedRequestDeviceId("blue.catbird.chat.enrollDevice", owner, null, body))
        assertThrows(IllegalArgumentException::class.java) { preparedRequestDeviceId("blue.catbird.chat.enrollDevice", "did:plc:bob", null, body) }
        assertThrows(IllegalArgumentException::class.java) { preparedRequestDeviceId("blue.catbird.chat.enrollDevice", owner, "22222222-2222-4222-8222-222222222222", body) }
        assertNull(preparedRequestDeviceId("blue.catbird.chat.getOwnDevices", owner, null, body))
    }

}
