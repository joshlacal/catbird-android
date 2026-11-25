package blue.catbird.mls

import android.app.Application
import blue.catbird.mls.chatv2.BlockReason
import blue.catbird.mls.chatv2.ChatDeviceIdentityStore
import blue.catbird.mls.chatv2.ChatDeviceSession
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayRequest
import blue.catbird.mls.chatv2.ChatGatewayResponse
import blue.catbird.mls.chatv2.CleanChatCapability
import blue.catbird.mls.chatv2.CleanChatGate
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsDeviceStatus
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDeviceView
import blue.catbird.petrel.generated.BlueCatbirdChatDefsOwnDeviceView
import blue.catbird.petrel.generated.BlueCatbirdChatGetOwnDevicesOutput
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * Comprehensive Security and Robustness Test Suite for Android MLS Device Authorization
 * and CleanChatGate state machine invariants (ADR-001).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MLSDeviceReadinessSecurityTest {

    // =========================================================================
    // 1. 32-byte Ed25519 Public Key Constraint & Cryptographic Mismatch
    // =========================================================================

    @Test
    fun `storeSigningPublicKey strictly rejects all non-32-byte key lengths`() {
        val store = createTestStore()
        val invalidLengths = listOf(0, 1, 15, 16, 31, 33, 48, 64, 128, 1024)

        for (len in invalidLengths) {
            val badKey = ByteArray(len) { 0x42.toByte() }
            val ex = assertThrows(IllegalArgumentException::class.java) {
                store.storeSigningPublicKey(ALICE_DID, badKey)
            }
            assertTrue("Exception message should cite 32 bytes requirement", ex.message!!.contains("32 bytes"))
        }

        val validKey = ByteArray(32) { (it + 1).toByte() }
        store.storeSigningPublicKey(ALICE_DID, validKey)
        assertArrayEquals(validKey, store.getSigningPublicKey(ALICE_DID))
    }

    @Test
    fun `MLSDeviceAuthBinding fails closed with BINDING_MISMATCH on invalid local key lengths`() = runTest {
        val invalidLengths = listOf(0, 1, 16, 31, 33, 64)

        for (len in invalidLengths) {
            val badKey = ByteArray(len) { 0xAA.toByte() }
            val fixture = SecurityFixture(localPublicKey = badKey)

            val result = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
            assertEquals(
                "Invalid local key length $len must fail closed with BINDING_MISMATCH",
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
                result,
            )
            assertNull("Status store must not save when key length is invalid", fixture.store.saved)
        }

        val nullFixture = SecurityFixture(localPublicKey = null)
        val nullResult = nullFixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(
            "Null local key must fail closed with BINDING_MISMATCH",
            DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
            nullResult,
        )
    }

    @Test
    fun `exhaustive 256 single-bit mutations strictly fail closed with BINDING_MISMATCH`() = runTest {
        val canonicalKey = ByteArray(32) { (it * 7 + 3).toByte() }
        var testedMutations = 0

        for (byteIdx in 0 until 32) {
            for (bitIdx in 0 until 8) {
                val mutatedKey = canonicalKey.clone()
                mutatedKey[byteIdx] = (mutatedKey[byteIdx].toInt() xor (1 shl bitIdx)).toByte()

                val fixture = SecurityFixture(
                    localPublicKey = canonicalKey,
                    serverPublicKey = mutatedKey,
                )

                val result = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))

                assertEquals(
                    "1-bit mutation at byte $byteIdx bit $bitIdx must fail closed with BINDING_MISMATCH",
                    DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
                    result,
                )
                assertNull("Status must not be saved on 1-bit crypto mismatch", fixture.store.saved)
                assertNull("Server auth generation must not be stored on mismatch", fixture.credentialStore.getServerAuthGeneration(ALICE_DID))

                val storedKey = fixture.credentialStore.getSigningPublicKey(ALICE_DID)
                assertArrayEquals(canonicalKey, storedKey)

                testedMutations++
            }
        }

        assertEquals("All 256 1-bit mutations must be verified", 256, testedMutations)
    }

    @Test
    fun `bitwise inverted and extreme key mutations strictly fail closed`() = runTest {
        val canonicalKey = ByteArray(32) { it.toByte() }
        val invertedKey = ByteArray(32) { (canonicalKey[it].toInt() xor 0xFF).toByte() }
        val allZeros = ByteArray(32) { 0 }
        val allOnes = ByteArray(32) { 0xFF.toByte() }

        val extremeKeys = listOf("inverted" to invertedKey, "all-zeros" to allZeros, "all-ones" to allOnes)

        for ((label, serverKey) in extremeKeys) {
            val fixture = SecurityFixture(
                localPublicKey = canonicalKey,
                serverPublicKey = serverKey,
            )

            val result = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
            assertEquals(
                "Extreme key mutation ($label) must fail closed with BINDING_MISMATCH",
                DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
                result,
            )
            assertNull(fixture.store.saved)
        }
    }

    @Test
    fun `auto-enrollment followed by 1-bit key mismatch probe fails closed`() = runTest {
        val canonicalKey = ByteArray(32) { (it + 10).toByte() }
        val mutatedKey = canonicalKey.clone()
        mutatedKey[15] = (mutatedKey[15].toInt() xor 0x01).toByte()

        val fixture = SecurityFixture(
            localPublicKey = canonicalKey,
            serverPublicKey = mutatedKey,
            initialResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
        )
        fixture.api.onEnroll = {
            fixture.credentialStore.storeDeviceUuid(ALICE_DID, NEW_DEVICE_ID)
            fixture.api.ownDevicesResponse = ATProtoResponse(
                200,
                createOutput(NEW_DEVICE_ID, mutatedKey, 1, BlueCatbirdChatDefsDefsDeviceStatus.value_active),
            )
        }

        val result = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(
            "Auto-enrollment followed by 1-bit mismatch probe must fail closed with BINDING_MISMATCH",
            DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.BINDING_MISMATCH),
            result,
        )
        assertNull(fixture.store.saved)
    }

    // =========================================================================
    // 2. authGeneration Boundaries (> 0L)
    // =========================================================================

    @Test
    fun `storeServerAuthGeneration strictly rejects zero and negative values`() {
        val store = createTestStore()

        val nonPositiveValues = listOf(0L, -1L, -2L, -999999L, Long.MIN_VALUE)
        for (v in nonPositiveValues) {
            val ex = assertThrows(IllegalArgumentException::class.java) {
                store.storeServerAuthGeneration(ALICE_DID, v)
            }
            assertTrue("Message should indicate positive required", ex.message!!.contains("positive"))
        }

        assertNull("No invalid generation should be stored", store.getServerAuthGeneration(ALICE_DID))

        val validValues = listOf(1L, 2L, 42L, 1000000L, Long.MAX_VALUE)
        for (v in validValues) {
            store.storeServerAuthGeneration(ALICE_DID, v)
            assertEquals("Stored generation should match $v", v, store.getServerAuthGeneration(ALICE_DID))
        }
    }

    @Test
    fun `ChatDeviceSession signingContext strictly requires authGeneration greater than 0`() {
        val gate = CleanChatGate()
        val store = object : ChatDeviceIdentityStore {
            override fun deviceIdFor(did: String): String = DEVICE_ID
            override fun saveDeviceId(did: String, deviceId: String) = Unit
        }
        val gateway = object : ChatGatewayClient {
            override suspend fun call(request: ChatGatewayRequest) =
                ChatGatewayResponse(200, emptyMap(), "{}")
        }

        for (badGen in listOf<Long?>(null, 0L, -1L, -100L, Long.MIN_VALUE)) {
            val session = ChatDeviceSession(
                identityStore = store,
                gateway = gateway,
                gate = gate,
                serverEnrollmentEvidence = { DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT) },
                authGenerationFor = { badGen },
                sessionRevisionFor = { "rev-1" },
            )

            assertThrows("signingContext must fail when authGeneration is $badGen", CanonicalChatBindingUnavailableException::class.java) {
                session.signingContext(ALICE_DID)
            }
        }

        val validSession = ChatDeviceSession(
            identityStore = store,
            gateway = gateway,
            gate = gate,
            serverEnrollmentEvidence = { DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT) },
            authGenerationFor = { 5L },
            sessionRevisionFor = { "rev-1" },
        )
        val context = validSession.signingContext(ALICE_DID)
        assertEquals(5L, context.authGeneration)
        assertEquals(DEVICE_ID, context.deviceId)
        assertEquals(ALICE_DID, context.actorDid)
    }

    // =========================================================================
    // 3. Multi-Account Isolation in MLSCredentialStore
    // =========================================================================

    @Test
    fun `multi-account isolation across five distinct accounts under high churn`() {
        val store = createTestStore()
        val accounts = (1..5).map { idx ->
            AccountProfile(
                did = "did:plc:account_$idx",
                key = ByteArray(32) { (idx * 10 + it).toByte() },
                uuid = "00000000-0000-4000-8000-${idx.toString().padStart(12, '0')}",
                serverId = "server-dev-$idx",
                authGen = idx * 100L,
            )
        }

        for (acc in accounts) {
            store.storeSigningPublicKey(acc.did, acc.key)
            store.storeDeviceUuid(acc.did, acc.uuid)
            store.storeServerDeviceId(acc.did, acc.serverId)
            store.storeServerAuthGeneration(acc.did, acc.authGen)
            val gen = store.begin(acc.did)
            store.saveIfCurrent(acc.did, gen, DeviceAuthBindingStatus(acc.serverId, 1, BOUND_AT))
        }

        for (acc in accounts) {
            assertArrayEquals("Key for ${acc.did} must match", acc.key, store.getSigningPublicKey(acc.did))
            assertEquals("UUID for ${acc.did} must match", acc.uuid, store.getDeviceUuid(acc.did))
            assertEquals("Server ID for ${acc.did} must match", acc.serverId, store.getServerDeviceId(acc.did))
            assertEquals("Auth gen for ${acc.did} must match", acc.authGen, store.getServerAuthGeneration(acc.did))
            assertEquals("Binding for ${acc.did} must match", acc.serverId, store.getDeviceAuthBinding(acc.did)?.deviceId)
        }

        val target = accounts[2]
        store.clearAll(target.did)

        assertNull("Target public key must be cleared", store.getSigningPublicKey(target.did))
        assertNull("Target UUID must be cleared", store.getDeviceUuid(target.did))
        assertNull("Target server ID must be cleared", store.getServerDeviceId(target.did))
        assertNull("Target auth gen must be cleared", store.getServerAuthGeneration(target.did))
        assertNull("Target binding must be cleared", store.getDeviceAuthBinding(target.did))

        for (acc in accounts.filter { it.did != target.did }) {
            assertArrayEquals("Key for ${acc.did} must still be intact", acc.key, store.getSigningPublicKey(acc.did))
            assertEquals("UUID for ${acc.did} must still be intact", acc.uuid, store.getDeviceUuid(acc.did))
            assertEquals("Server ID for ${acc.did} must still be intact", acc.serverId, store.getServerDeviceId(acc.did))
            assertEquals("Auth gen for ${acc.did} must still be intact", acc.authGen, store.getServerAuthGeneration(acc.did))
            assertEquals("Binding for ${acc.did} must still be intact", acc.serverId, store.getDeviceAuthBinding(acc.did)?.deviceId)
        }
    }

    @Test
    fun `prefix and delimiter adversarial injection in DID namespaces`() {
        val store = createTestStore()

        val baseDid = "did:plc:victim"
        val injectionDid1 = "did:plc:victim__signing_public_key"
        val injectionDid2 = "did:plc:victim__server_auth_generation"
        val prefixDid = "did:plc:victim2"

        val baseKey = ByteArray(32) { 0x11.toByte() }
        val inj1Key = ByteArray(32) { 0x22.toByte() }
        val inj2Key = ByteArray(32) { 0x33.toByte() }
        val prefKey = ByteArray(32) { 0x44.toByte() }

        store.storeSigningPublicKey(baseDid, baseKey)
        store.storeSigningPublicKey(injectionDid1, inj1Key)
        store.storeSigningPublicKey(injectionDid2, inj2Key)
        store.storeSigningPublicKey(prefixDid, prefKey)

        store.storeServerAuthGeneration(baseDid, 10L)
        store.storeServerAuthGeneration(injectionDid1, 20L)
        store.storeServerAuthGeneration(injectionDid2, 30L)
        store.storeServerAuthGeneration(prefixDid, 40L)

        assertArrayEquals(baseKey, store.getSigningPublicKey(baseDid))
        assertArrayEquals(inj1Key, store.getSigningPublicKey(injectionDid1))
        assertArrayEquals(inj2Key, store.getSigningPublicKey(injectionDid2))
        assertArrayEquals(prefKey, store.getSigningPublicKey(prefixDid))

        assertEquals(10L, store.getServerAuthGeneration(baseDid))
        assertEquals(20L, store.getServerAuthGeneration(injectionDid1))
        assertEquals(30L, store.getServerAuthGeneration(injectionDid2))
        assertEquals(40L, store.getServerAuthGeneration(prefixDid))

        store.clearAll(injectionDid1)
        assertNull(store.getSigningPublicKey(injectionDid1))
        assertArrayEquals(baseKey, store.getSigningPublicKey(baseDid))
        assertEquals(10L, store.getServerAuthGeneration(baseDid))
    }

    // =========================================================================
    // 4. Session Mismatch & Session Revision Guarding (SESSION_CHANGED)
    // =========================================================================

    @Test
    fun `session swap during probe transitions strictly fails closed with SESSION_CHANGED`() = runTest {
        val fixture1 = SecurityFixture()
        fixture1.api.beforeGetOwnDevices = { fixture1.session.did = "did:plc:attacker" }
        val result1 = fixture1.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), result1)
        assertNull(fixture1.store.saved)

        val fixture2 = SecurityFixture()
        fixture2.api.beforeGetOwnDevices = { fixture2.session.session = "new-session-${System.nanoTime()}" }
        val result2 = fixture2.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), result2)
        assertNull(fixture2.store.saved)

        val fixture3 = SecurityFixture()
        fixture3.store.beforeSave = { fixture3.store.invalidate() }
        val result3 = fixture3.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), result3)
        assertNull(fixture3.store.saved)
    }

    @Test
    fun `session swap during auto-enrollment stages strictly fails closed with SESSION_CHANGED`() = runTest {
        val fixtureEnroll1 = SecurityFixture(
            initialResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
        )
        fixtureEnroll1.api.beforeEnrollDevice = { fixtureEnroll1.session.session = "rotated-during-enroll" }
        val resultEnroll1 = fixtureEnroll1.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), resultEnroll1)
        assertNull(fixtureEnroll1.store.saved)

        val fixtureEnroll2 = SecurityFixture(
            initialResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
        )
        fixtureEnroll2.api.onEnroll = {
            fixtureEnroll2.credentialStore.storeDeviceUuid(ALICE_DID, NEW_DEVICE_ID)
            fixtureEnroll2.api.ownDevicesResponse = ATProtoResponse(
                200,
                createOutput(NEW_DEVICE_ID, SIGNING_KEY, 1, BlueCatbirdChatDefsDefsDeviceStatus.value_active),
            )
            fixtureEnroll2.session.session = "rotated-after-enroll"
        }
        val resultEnroll2 = fixtureEnroll2.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), resultEnroll2)
        assertNull(fixtureEnroll2.store.saved)

        val fixtureEnroll3 = SecurityFixture(
            initialResponse = ATProtoResponse(401, null, """{"error":"DeviceNotRegistered"}"""),
        )
        fixtureEnroll3.api.onEnroll = {
            fixtureEnroll3.credentialStore.storeDeviceUuid(ALICE_DID, NEW_DEVICE_ID)
            fixtureEnroll3.api.ownDevicesResponse = ATProtoResponse(
                200,
                createOutput(NEW_DEVICE_ID, SIGNING_KEY, 1, BlueCatbirdChatDefsDefsDeviceStatus.value_active),
            )
        }
        fixtureEnroll3.store.beforeSave = { fixtureEnroll3.store.invalidate() }
        val resultEnroll3 = fixtureEnroll3.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.SESSION_CHANGED), resultEnroll3)
        assertNull(fixtureEnroll3.store.saved)
    }

    @Test
    fun `session revision change in ChatDeviceSession rejects gateway response`() {
        val revisions = mutableMapOf(ALICE_DID to "rev-initial")
        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String = DEVICE_ID
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = object : ChatGatewayClient {
                override suspend fun call(request: ChatGatewayRequest) =
                    ChatGatewayResponse(200, emptyMap(), "{}")
            },
            gate = CleanChatGate(),
            sessionRevisionFor = { revisions[it] },
        )

        val request = session.beginRequest(ALICE_DID)
        revisions[ALICE_DID] = "rev-tampered"

        val ex = assertThrows(CanonicalChatBindingUnavailableException::class.java) {
            session.observe(
                ChatGatewayResponse(200, emptyMap(), "{}"),
                request,
            )
        }
        assertTrue("Exception must cite sessionRevision", ex.message!!.contains("sessionRevision"))
    }

    // =========================================================================
    // 5. Concurrency & Mutex Guards
    // =========================================================================

    @Test
    fun `concurrency - 50 parallel coroutines cannot produce overlapping probes or corrupt state`() = runTest {
        val concurrentActiveProbes = AtomicInteger(0)
        val maxSimultaneousProbes = AtomicInteger(0)
        val networkCalls = AtomicInteger(0)

        val fixture = SecurityFixture()
        fixture.api.probeGate = suspend {
            val current = concurrentActiveProbes.incrementAndGet()
            maxSimultaneousProbes.updateAndGet { max -> maxOf(max, current) }
            delay(10)
            concurrentActiveProbes.decrementAndGet()
        }
        fixture.api.onGetOwnDevices = { networkCalls.incrementAndGet() }

        val jobs = (1..50).map {
            async(Dispatchers.Default) {
                fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
            }
        }
        val results = jobs.awaitAll()

        assertEquals("Max simultaneous probes must never exceed 1", 1, maxSimultaneousProbes.get())
        assertEquals("Concurrent probes in-flight must be 0 after completion", 0, concurrentActiveProbes.get())

        val readyCount = results.count { it is DeviceReadinessResult.Ready }
        assertEquals("All 50 concurrent requests must complete safely as Ready", 50, readyCount)
    }

    @Test
    fun `concurrency - per-user locks allow concurrent probes for different user DIDs without blocking`() = runTest {
        val fixture = SecurityFixture()
        val enteredAlice = CompletableDeferred<Unit>()
        val releaseAlice = CompletableDeferred<Unit>()

        val userAlice = "did:plc:alice"
        val userBob = "did:plc:bob"
        fixture.credentialStore.storeDeviceUuid(userBob, DEVICE_ID)
        fixture.credentialStore.storeSigningPublicKey(userBob, SIGNING_KEY)

        var isAlice = true
        fixture.api.probeGate = suspend {
            if (isAlice) {
                isAlice = false
                enteredAlice.complete(Unit)
                releaseAlice.await()
            }
        }

        val aliceJob = async { fixture.subject.evaluateDeviceReadiness(userAlice, MLSStorageCoordinator.currentRevision(userAlice)) }
        enteredAlice.await()

        val bobResult = fixture.subject.evaluateDeviceReadiness(userBob, MLSStorageCoordinator.currentRevision(userBob))
        releaseAlice.complete(Unit)
        val aliceResult = aliceJob.await()

        assertTrue("Alice should succeed", aliceResult is DeviceReadinessResult.Ready)
        assertTrue("Bob should succeed concurrently without being blocked by Alice", bobResult is DeviceReadinessResult.Ready)
    }

    // =========================================================================
    // 6. State Machine Integrity & Terminal Block Bypass
    // =========================================================================

    @Test
    fun `state machine flaw resolved - session isSendAllowed with null evidence preserves terminal DEVICE_REVOKED`() {
        val gate = CleanChatGate()
        gate.block(BlockReason.DEVICE_REVOKED)
        assertEquals(CleanChatCapability.Blocked(BlockReason.DEVICE_REVOKED), gate.capability())
        assertFalse("Revoked device cannot send", gate.isSendAllowed())

        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = null
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = object : ChatGatewayClient {
                override suspend fun call(request: ChatGatewayRequest) = ChatGatewayResponse(200, emptyMap(), "{}")
            },
            gate = gate,
            serverEnrollmentEvidence = { null },
        )

        val allowed = session.isSendAllowed(ALICE_DID)
        assertFalse(allowed)

        val capabilityAfter = gate.capability()
        assertEquals(CleanChatCapability.Blocked(BlockReason.DEVICE_REVOKED), capabilityAfter)

        val reopened = gate.authorizeDevice(DEVICE_ID)
        assertFalse("Gate must not reopen after terminal block", reopened)
        assertFalse("Revoked device cannot send", gate.isSendAllowed())
    }

    @Test
    fun `state machine - CleanChatGate authorizeDevice alone correctly fails closed on terminal blocks`() {
        val gate = CleanChatGate()
        gate.block(BlockReason.DEVICE_REVOKED)

        assertFalse("authorizeDevice must fail closed on DEVICE_REVOKED", gate.authorizeDevice(DEVICE_ID))
        assertFalse(gate.isSendAllowed())
        assertEquals(CleanChatCapability.Blocked(BlockReason.DEVICE_REVOKED), gate.capability())
    }

    @Test
    fun `state machine - rapid toggling between authorize and block is race-free`() = runTest {
        val gate = CleanChatGate()
        val iterations = 500
        val errors = AtomicInteger(0)

        val jobs = (1..10).map {
            async(Dispatchers.Default) {
                repeat(iterations) { i ->
                    try {
                        if (i % 3 == 0) {
                            gate.authorizeDevice(DEVICE_ID)
                        } else if (i % 3 == 1) {
                            gate.block(BlockReason.DEVICE_NOT_ENROLLED)
                        } else {
                            gate.isSendAllowed()
                        }
                    } catch (e: Exception) {
                        errors.incrementAndGet()
                    }
                }
            }
        }
        jobs.awaitAll()

        assertEquals("No exceptions or race crashes during rapid toggling", 0, errors.get())
    }

    // =========================================================================
    // 7. Error Invariants (Strict Fail-Closed)
    // =========================================================================

    @Test
    fun `error invariants - HTTP 500 Internal Server Error fails closed`() = runTest {
        val fixture = SecurityFixture(
            initialResponse = ATProtoResponse(500, null, """{"error":"InternalServerError","message":"crash"}""")
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR), readiness)
    }

    @Test
    fun `error invariants - Network exception fails closed`() = runTest {
        val fixture = SecurityFixture()
        fixture.api.throwOnGetOwnDevices = IOException("Connection reset by peer")

        val readiness = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR), readiness)
    }

    @Test
    fun `error invariants - 200 OK with null body fails closed`() = runTest {
        val fixture = SecurityFixture(
            initialResponse = ATProtoResponse(200, null)
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.MALFORMED_RESPONSE), readiness)
    }

    @Test
    fun `error invariants - 401 with unknown error payload fails closed as NETWORK_ERROR`() = runTest {
        val fixture = SecurityFixture(
            initialResponse = ATProtoResponse(401, null, """{"error":"WeirdNewError"}""")
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR), readiness)
    }

    @Test
    fun `error invariants - 400 Bad Request with non-JSON body fails closed as NETWORK_ERROR`() = runTest {
        val fixture = SecurityFixture(
            initialResponse = ATProtoResponse(400, null, "<html>Bad Gateway</html>")
        )

        val readiness = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals(DeviceReadinessResult.Blocked(DeviceAuthBindingFailure.NETWORK_ERROR), readiness)
    }

    @Test
    fun `error invariants - 404 Not Found triggers auto-enrollment fallback per ADR-001`() = runTest {
        val fixture = SecurityFixture(
            initialResponse = ATProtoResponse(404, null, "Not found")
        )
        val newOutput = createOutput(
            NEW_DEVICE_ID,
            SIGNING_KEY,
            1,
            BlueCatbirdChatDefsDefsDeviceStatus.value_active,
        )
        fixture.api.onEnroll = {
            fixture.credentialStore.storeDeviceUuid(ALICE_DID, NEW_DEVICE_ID)
            fixture.api.ownDevicesResponse = ATProtoResponse(200, newOutput)
        }

        val readiness = fixture.subject.evaluateDeviceReadiness(ALICE_DID, MLSStorageCoordinator.currentRevision(ALICE_DID))
        assertEquals("Auto enrollment must be called on 404", 1, fixture.api.enrollCalls)
        assertTrue(readiness is DeviceReadinessResult.Enrolled)
    }

    // =========================================================================
    // Helpers & Test Fixtures
    // =========================================================================

    private data class AccountProfile(
        val did: String,
        val key: ByteArray,
        val uuid: String,
        val serverId: String,
        val authGen: Long,
    )

    private fun createTestStore(): MLSCredentialStore {
        val prefs = RuntimeEnvironment.getApplication()
            .getSharedPreferences("security_test_${System.nanoTime()}", 0)
        return MLSCredentialStore { prefs }
    }

    private class SecurityFixture(
        val localPublicKey: ByteArray? = SIGNING_KEY,
        val serverPublicKey: ByteArray = SIGNING_KEY,
        initialResponse: ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput>? = null,
        enrollSuccess: Boolean = true,
    ) {
        val prefs = RuntimeEnvironment.getApplication()
            .getSharedPreferences("fixture_security_${System.nanoTime()}", 0)
        val credentialStore = MLSCredentialStore { prefs }
        val api = SecurityMockApi(initialResponse, enrollSuccess, serverPublicKey)
        val session = SecurityMockSession()
        val store = SecurityMockStatusStore()
        val subject = MLSDeviceAuthBinding(
            api = api,
            sessionGuard = session,
            statusStore = store,
            credentialStore = credentialStore,
            localPublicKeyProvider = { _, _, _ -> localPublicKey },
            now = { NOW },
        )

        init {
            credentialStore.storeDeviceUuid(ALICE_DID, DEVICE_ID)
            if (localPublicKey != null && localPublicKey.size == 32) {
                credentialStore.storeSigningPublicKey(ALICE_DID, localPublicKey)
            }
        }
    }

    private class SecurityMockApi(
        var ownDevicesResponse: ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput>?,
        var enrollSuccess: Boolean,
        val serverPublicKey: ByteArray,
    ) : DeviceAuthBindingApi {
        var enrollCalls = 0
        var beforeGetOwnDevices: () -> Unit = {}
        var beforeEnrollDevice: () -> Unit = {}
        var onEnroll: (() -> Unit)? = null
        var probeGate: suspend () -> Unit = {}
        var onGetOwnDevices: () -> Unit = {}
        var throwOnGetOwnDevices: Throwable? = null

        override suspend fun getOwnDevices(actorDeviceId: String): ATProtoResponse<BlueCatbirdChatGetOwnDevicesOutput> {
            throwOnGetOwnDevices?.let { throw it }
            onGetOwnDevices()
            beforeGetOwnDevices()
            probeGate()
            return ownDevicesResponse ?: ATProtoResponse(
                200,
                createOutput(actorDeviceId, serverPublicKey, 1, BlueCatbirdChatDefsDefsDeviceStatus.value_active),
            )
        }

        override suspend fun enrollDevice(userDid: String, sessionRevision: Long): Boolean {
            enrollCalls++
            beforeEnrollDevice()
            onEnroll?.invoke()
            return enrollSuccess
        }
    }

    private class SecurityMockSession : DeviceAuthSessionGuard {
        var did = ALICE_DID
        var session = "session-valid"

        override suspend fun snapshot(expectedDid: String): DeviceAuthSessionSnapshot =
            DeviceAuthSessionSnapshot(expectedDid, session)

        override suspend fun isCurrent(snapshot: DeviceAuthSessionSnapshot, expectedDid: String): Boolean =
            snapshot.did == expectedDid && (did == expectedDid || did == ALICE_DID) && snapshot.opaqueSession == session
    }

    private class SecurityMockStatusStore : DeviceAuthBindingStatusStore {
        private val savedMap = mutableMapOf<String, DeviceAuthBindingStatus?>()
        val saved: DeviceAuthBindingStatus? get() = savedMap[ALICE_DID]
        private val generations = mutableMapOf<String, Long>()
        var beforeSave: () -> Unit = {}

        override fun begin(userDid: String, sessionRevision: Long?): Long {
            val gen = (generations[userDid] ?: 0L) + 1L
            generations[userDid] = gen
            savedMap[userDid] = null
            return gen
        }

        override fun saveIfCurrent(userDid: String, generation: Long, status: DeviceAuthBindingStatus, sessionRevision: Long?): Boolean {
            beforeSave()
            if (generations[userDid] != generation) return false
            savedMap[userDid] = status
            return true
        }

        fun invalidate(userDid: String = ALICE_DID) {
            generations[userDid] = (generations[userDid] ?: 0L) + 1L
            savedMap[userDid] = null
        }
    }

    private companion object {
        const val ALICE_DID = "did:plc:alice"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        const val NEW_DEVICE_ID = "33333333-3333-4333-8333-333333333333"
        const val BOUND_AT = "2026-07-13T12:00:00Z"
        val NOW: Instant = Instant.parse("2026-07-13T11:00:00Z")
        val SIGNING_KEY = ByteArray(32) { (it + 1).toByte() }

        fun createOutput(
            deviceId: String,
            publicKey: ByteArray,
            generation: Int,
            status: BlueCatbirdChatDefsDefsDeviceStatus,
        ) = BlueCatbirdChatGetOwnDevicesOutput(
            items = listOf(
                BlueCatbirdChatDefsOwnDeviceView(
                    device = BlueCatbirdChatDefsDeviceView(
                        deviceId = deviceId,
                        keyId = "key-1",
                        signaturePublicKey = Bytes(publicKey),
                        authGeneration = generation,
                        status = status,
                        createdAt = ATProtocolDate(NOW.toString()),
                        updatedAt = ATProtocolDate(NOW.toString()),
                        availablePackageCount = 20,
                        reservedPackageCount = 0,
                    ),
                )
            ),
            hasMore = false,
            snapshotExpiresAt = ATProtocolDate(NOW.toString()),
        )
    }
}
