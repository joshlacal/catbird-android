package blue.catbird.mls

import android.app.Application
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsDeviceStatus
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDeviceView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsOwnDeviceView
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesOutput
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MLSDeviceAuthBindingTest {

    @Test
    fun `evaluates active matching device row as ready and saves status`() = runTest {
        val fixture = Fixture()

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))

        assertTrue(readiness is DeviceReadinessResult.Ready)
        val ready = readiness as DeviceReadinessResult.Ready
        assertEquals(DEVICE_ID, ready.deviceId)
        assertEquals(1L, ready.authGeneration)
        assertArrayEquals(SIGNING_PUBLIC_KEY, ready.signaturePublicKey)

        assertEquals(DEVICE_ID, fixture.store.saved?.deviceId)
        assertEquals(1, fixture.store.saved?.bindingVersion)
        assertEquals(NOW.toString(), fixture.store.saved?.boundAt)
        assertArrayEquals(SIGNING_PUBLIC_KEY, fixture.credentialStore.getSigningPublicKey(USER_DID))
        assertEquals(DEVICE_ID, fixture.credentialStore.getServerDeviceId(USER_DID))
        assertEquals(1L, fixture.credentialStore.getServerAuthGeneration(USER_DID))

        val bound = fixture.subject.bind(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DEVICE_ID, bound.deviceId)
        assertEquals(1, bound.bindingVersion)
    }

    @Test
    fun `fails closed with DEVICE_REVOKED when device row is revoked in 200 response`() = runTest {
        val revokedOutput = FakeAdr001Api.createDefaultOutput(
            DEVICE_ID,
            SIGNING_PUBLIC_KEY,
            1,
            BlueCatbirdChatDefsDefsDeviceStatus.value_revoked,
        )
        val fixture = Fixture(ownDevicesResponse = ATProtoResponse(200, revokedOutput))

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED), readiness)
        assertNull(fixture.store.saved)

        fixture.expectFailure(DeviceAuthBindingFailure.DEVICE_REVOKED)
    }

    @Test
    fun `fails closed with DEVICE_REVOKED when server returns 401 DeviceRevoked`() = runTest {
        val fixture = Fixture(
            ownDevicesResponse = ATProtoResponse(401, null, """{"error":"DeviceRevoked"}"""),
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_REVOKED), readiness)
        assertNull(fixture.store.saved)

        fixture.expectFailure(DeviceAuthBindingFailure.DEVICE_REVOKED)
    }

    @Test
    fun `triggers automatic enrollment when 401 DeviceNotRegistered and transitions to enrolled`() = runTest {
        val fixture = Fixture(
            ownDevicesResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
        )
        val newOutput = FakeAdr001Api.createDefaultOutput(
            NEW_DEVICE_ID,
            SIGNING_PUBLIC_KEY,
            1,
            BlueCatbirdChatDefsDefsDeviceStatus.value_active,
        )
        fixture.api.onEnroll = {
            fixture.credentialStore.storeDeviceUuid(USER_DID, NEW_DEVICE_ID)
            fixture.api.ownDevicesResponse = ATProtoResponse(200, newOutput)
        }

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))

        assertEquals(1, fixture.api.enrollCalls)
        assertTrue(readiness is DeviceReadinessResult.Enrolled)
        val enrolled = readiness as DeviceReadinessResult.Enrolled
        assertEquals(NEW_DEVICE_ID, enrolled.deviceId)
        assertEquals(1L, enrolled.authGeneration)
        assertArrayEquals(SIGNING_PUBLIC_KEY, enrolled.signaturePublicKey)

        assertEquals(NEW_DEVICE_ID, fixture.store.saved?.deviceId)
        assertEquals(NEW_DEVICE_ID, fixture.credentialStore.getServerDeviceId(USER_DID))
    }

    @Test
    fun `triggers automatic enrollment when device row is missing from items list`() = runTest {
        val emptyOutput = BlueCatbirdChatGetOwnDevicesOutput(
            items = emptyList(),
            hasMore = false,
            snapshotExpiresAt = ATProtocolDate(NOW.toString()),
        )
        val fixture = Fixture(ownDevicesResponse = ATProtoResponse(200, emptyOutput))
        val newOutput = FakeAdr001Api.createDefaultOutput(
            NEW_DEVICE_ID,
            SIGNING_PUBLIC_KEY,
            1,
            BlueCatbirdChatDefsDefsDeviceStatus.value_active,
        )
        fixture.api.onEnroll = {
            fixture.credentialStore.storeDeviceUuid(USER_DID, NEW_DEVICE_ID)
            fixture.api.ownDevicesResponse = ATProtoResponse(200, newOutput)
        }

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))

        assertEquals(1, fixture.api.enrollCalls)
        assertTrue(readiness is DeviceReadinessResult.Enrolled)
        assertEquals(NEW_DEVICE_ID, (readiness as DeviceReadinessResult.Enrolled).deviceId)
    }

    @Test
    fun `fails closed when auto-enrollment fails`() = runTest {
        val fixture = Fixture(
            ownDevicesResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
            enrollSuccess = false,
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.DEVICE_NOT_FOUND), readiness)
        assertNull(fixture.store.saved)
    }

    @Test
    fun `fails closed with BINDING_MISMATCH when server public key does not match local key`() = runTest {
        val otherKey = ByteArray(32) { 0x99.toByte() }
        val mismatchOutput = FakeAdr001Api.createDefaultOutput(
            DEVICE_ID,
            otherKey,
            1,
            BlueCatbirdChatDefsDefsDeviceStatus.value_active,
        )
        val fixture = Fixture(ownDevicesResponse = ATProtoResponse(200, mismatchOutput))

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH), readiness)
        assertNull(fixture.store.saved)

        fixture.expectFailure(DeviceAuthBindingFailure.BINDING_MISMATCH)
    }

    @Test
    fun `fails closed with BINDING_MISMATCH when local public key is missing or not 32 bytes`() = runTest {
        val fixtureNullKey = Fixture(localPublicKey = null)
        assertEquals(
            DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
            fixtureNullKey.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID)),
        )

        val fixtureShortKey = Fixture(localPublicKey = ByteArray(31))
        assertEquals(
            DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
            fixtureShortKey.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID)),
        )
    }

    @Test
    fun `a stale storage revision cannot begin a probe or invalidate a newer binding`() = runTest {
        val fixture = Fixture()
        val revision = MLSStorageCoordinator.currentRevision(USER_DID)
        MLSStorageCoordinator.nextRevision(USER_DID)

        val result = fixture.subject.evaluateDeviceReadiness(USER_DID, revision)

        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), result)
        assertEquals(0, fixture.store.clearCalls)
        assertEquals(0, fixture.api.getOwnDevicesCalls)
    }

    @Test
    fun `same DID relogin while probing cannot persist old session credentials`() = runTest {
        val fixture = Fixture()
        val revision = MLSStorageCoordinator.currentRevision(USER_DID)
        fixture.api.beforeGetOwnDevices = { MLSStorageCoordinator.nextRevision(USER_DID) }

        val result = fixture.subject.evaluateDeviceReadiness(USER_DID, revision)

        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), result)
        assertNull(fixture.store.saved)
        assertNull(fixture.credentialStore.getServerAuthGeneration(USER_DID))
    }

    @Test
    fun `rejects account change during readiness probe`() = runTest {
        val fixture = Fixture()
        fixture.api.beforeGetOwnDevices = { fixture.session.did = "did:plc:bob" }

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), readiness)
        assertNull(fixture.store.saved)

        fixture.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)
    }

    @Test
    fun `rejects gateway session change during readiness probe`() = runTest {
        val fixture = Fixture()
        fixture.api.beforeGetOwnDevices = { fixture.session.session = "session-${System.nanoTime()}" }

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), readiness)
        assertNull(fixture.store.saved)

        fixture.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)
    }

    @Test
    fun `rejects direct auth mode without gateway support`() = runTest {
        val fixture = Fixture()
        fixture.session.gatewaySupported = false

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.GATEWAY_REQUIRED), readiness)
        assertEquals(0, fixture.api.getOwnDevicesCalls)

        fixture.expectFailure(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
    }

    @Test
    fun `concurrent readiness evaluations coalesce safely without failing`() = runTest {
        val enteredProbe = CompletableDeferred<Unit>()
        val releaseProbe = CompletableDeferred<Unit>()
        val fixture = Fixture()
        fixture.api.probeGate = suspend {
            enteredProbe.complete(Unit)
            releaseProbe.await()
        }

        val first = async { fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID)) }
        enteredProbe.await()

        val second = async { fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID)) }

        releaseProbe.complete(Unit)
        val firstResult = first.await()
        val secondResult = second.await()

        assertTrue("First call must succeed", firstResult is DeviceReadinessResult.Ready)
        assertTrue("Second call must succeed via coalescing", secondResult is DeviceReadinessResult.Ready)
        assertEquals("Network probe must only execute once for concurrent calls", 1, fixture.api.getOwnDevicesCalls)
    }

    @Test
    fun `multiple concurrent coroutines calling evaluateDeviceReadiness complete safely`() = runTest {
        val fixture = Fixture()
        val jobs = (1..10).map {
            async { fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID)) }
        }
        val results = jobs.awaitAll()
        assertTrue("All concurrent coroutines must succeed", results.all { it is DeviceReadinessResult.Ready })
    }

    @Test
    fun `concurrent probes for different user DIDs run in parallel without blocking`() = runTest {
        val multiUserSession = object : DeviceAuthSessionGuard {
            override suspend fun snapshot(expectedDid: String): DeviceAuthSessionSnapshot =
                DeviceAuthSessionSnapshot(expectedDid, "session-multi")

            override suspend fun isCurrent(snapshot: DeviceAuthSessionSnapshot, expectedDid: String): Boolean =
                snapshot.did == expectedDid && snapshot.opaqueSession == "session-multi"
        }
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("test_multi_${System.nanoTime()}", 0)
        val credentialStore = MLSCredentialStore { prefs }
        val api = FakeAdr001Api()
        val store = FakeStore()
        val subject = MLSDeviceAuthBinding(
            api = api,
            sessionGuard = multiUserSession,
            statusStore = store,
            credentialStore = credentialStore,
            localPublicKeyProvider = { _, _, _ -> SIGNING_PUBLIC_KEY },
            now = { NOW },
        )

        val userAlice = "did:plc:alice"
        val userBob = "did:plc:bob"
        credentialStore.storeDeviceUuid(userAlice, DEVICE_ID)
        credentialStore.storeSigningPublicKey(userAlice, SIGNING_PUBLIC_KEY)
        credentialStore.storeDeviceUuid(userBob, NEW_DEVICE_ID)
        credentialStore.storeSigningPublicKey(userBob, SIGNING_PUBLIC_KEY)

        val aliceResult = async { subject.evaluateDeviceReadiness(userAlice, MLSStorageCoordinator.currentRevision(userAlice)) }
        val bobResult = async { subject.evaluateDeviceReadiness(userBob, MLSStorageCoordinator.currentRevision(userBob)) }

        val results = awaitAll(aliceResult, bobResult)
        assertTrue(results.all { it is DeviceReadinessResult.Ready })
    }

    @Test
    fun `auto-enrollment with real MLSCredentialStore where clearAll bumps generation succeeds`() = runTest {
        val context = RuntimeEnvironment.getApplication().applicationContext
        val prefs = context.getSharedPreferences("test_real_store_${System.nanoTime()}", 0)
        val realStore = MLSCredentialStore { prefs }

        val newOutput = FakeAdr001Api.createDefaultOutput(
            NEW_DEVICE_ID,
            SIGNING_PUBLIC_KEY,
            1,
            BlueCatbirdChatDefsDefsDeviceStatus.value_active,
        )

        val api = FakeAdr001Api(
            ownDevicesResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
        )
        api.onEnroll = {
            // In production, enrollDevice invokes clearAll, which bumps KEY_DEVICE_AUTH_GENERATION
            realStore.clearAll(USER_DID)
            realStore.storeDeviceUuid(USER_DID, NEW_DEVICE_ID)
            api.ownDevicesResponse = ATProtoResponse(200, newOutput)
        }

        val session = FakeSession()
        val binding = MLSDeviceAuthBinding(
            api = api,
            sessionGuard = session,
            statusStore = realStore,
            credentialStore = realStore,
            localPublicKeyProvider = { _, _, _ -> SIGNING_PUBLIC_KEY },
            now = { NOW },
        )

        // Pre-populate with initial device
        realStore.storeDeviceUuid(USER_DID, DEVICE_ID)
        realStore.storeSigningPublicKey(USER_DID, SIGNING_PUBLIC_KEY)

        val readiness = binding.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))

        assertEquals(1, api.enrollCalls)
        assertTrue("Readiness must be Enrolled, not Blocked(SESSION_CHANGED)", readiness is DeviceReadinessResult.Enrolled)
        val enrolled = readiness as DeviceReadinessResult.Enrolled
        assertEquals(NEW_DEVICE_ID, enrolled.deviceId)
        assertEquals(1L, enrolled.authGeneration)
        assertArrayEquals(SIGNING_PUBLIC_KEY, enrolled.signaturePublicKey)

        val savedStatus = realStore.getDeviceAuthBinding(USER_DID)
        assertEquals(NEW_DEVICE_ID, savedStatus?.deviceId)
        assertEquals(NEW_DEVICE_ID, realStore.getServerDeviceId(USER_DID))
        assertEquals(1L, realStore.getServerAuthGeneration(USER_DID))
    }

    @Test
    fun `cancellation never persists status`() = runTest {
        val enteredProbe = CompletableDeferred<Unit>()
        val fixture = Fixture()
        fixture.api.probeGate = suspend {
            enteredProbe.complete(Unit)
            CompletableDeferred<Unit>().await()
        }

        val job = launch { fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID)) }
        enteredProbe.await()

        job.cancelAndJoin()

        assertNull(fixture.store.saved)
    }

    @Test
    fun `invalidates restored status before probe attempt`() = runTest {
        val fixture = Fixture(
            ownDevicesResponse = ATProtoResponse(500, null, "server error"),
        )
        fixture.store.saved = DeviceAuthBindingStatus(OTHER_DEVICE_ID, 1, BOUND_AT)

        fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))

        assertNull(fixture.store.saved)
        assertEquals(1, fixture.store.clearCalls)
    }

    @Test
    fun `invalidation between probe and save cannot resurrect status`() = runTest {
        val fixture = Fixture()
        fixture.store.beforeSave = { fixture.store.invalidate() }

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), readiness)
        assertNull(fixture.store.saved)

        fixture.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)
    }

    @Test
    fun `network error returns Blocked NETWORK_ERROR`() = runTest {
        val fixture = Fixture(
            ownDevicesResponse = ATProtoResponse(0, null, null),
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR), readiness)
    }

    private suspend fun Fixture.expectFailure(expected: DeviceAuthBindingFailure) {
        try {
            subject.bind(USER_DID, MLSStorageCoordinator.currentRevision(USER_DID))
            fail("Expected $expected")
        } catch (error: DeviceAuthBindingException) {
            assertEquals(expected, error.failure)
        }
    }

    private class Fixture(
        var localPublicKey: ByteArray? = SIGNING_PUBLIC_KEY,
        ownDevicesResponse: ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput>? = null,
        enrollSuccess: Boolean = true,
        initialLocalDeviceId: String? = DEVICE_ID,
    ) {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("test_auth_${System.nanoTime()}", 0)
        val credentialStore = MLSCredentialStore { prefs }
        val api = FakeAdr001Api(ownDevicesResponse, enrollSuccess)
        val session = FakeSession()
        val store = FakeStore()
        val subject = MLSDeviceAuthBinding(
            api = api,
            sessionGuard = session,
            statusStore = store,
            credentialStore = credentialStore,
            localPublicKeyProvider = { _, _, _ -> localPublicKey },
            now = { NOW },
        )

        init {
            if (initialLocalDeviceId != null) {
                credentialStore.storeDeviceUuid(USER_DID, initialLocalDeviceId)
            }
            if (localPublicKey != null && localPublicKey!!.size == 32) {
                credentialStore.storeSigningPublicKey(USER_DID, localPublicKey!!)
            }
        }
    }

    private class FakeAdr001Api(
        var ownDevicesResponse: ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput>? = null,
        var enrollSuccess: Boolean = true,
    ) : DeviceAuthBindingApi {
        var getOwnDevicesCalls = 0
        var enrollCalls = 0
        var lastActorDeviceId: String? = null
        var probeGate: suspend () -> Unit = {}
        var beforeGetOwnDevices: () -> Unit = {}
        var beforeEnrollDevice: () -> Unit = {}
        var onEnroll: (() -> Unit)? = null

        override suspend fun getOwnDevices(actorDeviceId: String): ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput> {
            getOwnDevicesCalls++
            lastActorDeviceId = actorDeviceId
            beforeGetOwnDevices()
            probeGate()
            return ownDevicesResponse ?: ATProtoResponse(
                responseCode = 200,
                data = createDefaultOutput(
                    actorDeviceId,
                    SIGNING_PUBLIC_KEY,
                    1,
                    BlueCatbirdChatDefsDefsDeviceStatus.value_active,
                ),
            )
        }

        override suspend fun enrollDevice(userDid: String, sessionRevision: Long): Boolean {
            enrollCalls++
            beforeEnrollDevice()
            onEnroll?.invoke()
            return enrollSuccess
        }

        companion object {
            fun createDefaultDeviceView(
                deviceId: String,
                publicKey: ByteArray,
                generation: Int,
                status: BlueCatbirdChatDefsDefsDeviceStatus,
            ) = BlueCatbirdChatDefsDeviceView(
                deviceId = deviceId,
                keyId = "key-1",
                signaturePublicKey = Bytes(publicKey),
                authGeneration = generation,
                status = status,
                createdAt = ATProtocolDate(NOW.toString()),
                updatedAt = ATProtocolDate(NOW.toString()),
                availablePackageCount = 20,
                reservedPackageCount = 0,
            )

            fun createDefaultOutput(
                deviceId: String,
                publicKey: ByteArray,
                generation: Int,
                status: BlueCatbirdChatDefsDefsDeviceStatus,
            ) = BlueCatbirdChatGetOwnDevicesOutput(
                items = listOf(
                    BlueCatbirdChatDefsOwnDeviceView(
                        device = createDefaultDeviceView(deviceId, publicKey, generation, status),
                    )
                ),
                hasMore = false,
                snapshotExpiresAt = ATProtocolDate(NOW.toString()),
            )
        }
    }

    private class FakeSession : DeviceAuthSessionGuard {
        var did = USER_DID
        var session = "session-a"
        var gatewaySupported = true

        override suspend fun snapshot(expectedDid: String): DeviceAuthSessionSnapshot {
            if (!gatewaySupported) throw DeviceAuthBindingException(DeviceAuthBindingFailure.GATEWAY_REQUIRED)
            return DeviceAuthSessionSnapshot(did, session)
        }

        override suspend fun isCurrent(snapshot: DeviceAuthSessionSnapshot, expectedDid: String): Boolean =
            snapshot.did == expectedDid && did == expectedDid && snapshot.opaqueSession == session
    }

    private class FakeStore : DeviceAuthBindingStatusStore {
        var saved: DeviceAuthBindingStatus? = null
        var clearCalls = 0
        var generation = 0L
        var beforeSave: () -> Unit = {}

        override fun begin(userDid: String, sessionRevision: Long?): Long {
            generation++
            clearCalls++
            saved = null
            return generation
        }

        override fun saveIfCurrent(
            userDid: String,
            generation: Long,
            status: DeviceAuthBindingStatus,
            sessionRevision: Long?,
        ): Boolean {
            beforeSave()
            if (this.generation != generation) return false
            saved = status
            return true
        }

        fun invalidate() {
            generation++
            saved = null
        }
    }

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        const val NEW_DEVICE_ID = "33333333-3333-4333-8333-333333333333"
        const val OTHER_DEVICE_ID = "22222222-2222-4222-8222-222222222222"
        const val BOUND_AT = "2026-07-13T12:00:00Z"
        val NOW: Instant = Instant.parse("2026-07-13T11:00:00Z")
        val SIGNING_PUBLIC_KEY = ByteArray(32) { (it + 1).toByte() }
    }
}
