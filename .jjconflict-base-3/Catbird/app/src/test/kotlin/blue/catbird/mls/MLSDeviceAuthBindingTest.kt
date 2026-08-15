package blue.catbird.mls

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

class MLSDeviceAuthBindingTest {

    @Test
    fun `signs exact challenge and completes exact device and version`() = runTest {
        val fixture = Fixture()

        val result = fixture.subject.bind(USER_DID)

        assertArrayEquals(CHALLENGE, fixture.signer.received)
        assertEquals(USER_DID, fixture.signer.receivedUserDid)
        assertArrayEquals(SIGNATURE, fixture.api.completedSignature)
        assertEquals(DEVICE_ID, fixture.api.completedDeviceId)
        assertEquals(STATUS, result)
        assertEquals(STATUS, fixture.store.saved)
    }

    @Test
    fun `rejects invalid challenges before signing`() = runTest {
        val invalid = listOf(
            ByteArray(0) to FUTURE,
            ByteArray(513) to FUTURE,
            CHALLENGE to NOW,
        )

        invalid.forEach { (challenge, expiry) ->
            val fixture = Fixture(challenge = challenge, expiresAt = expiry)
            fixture.expectFailure(DeviceAuthBindingFailure.INVALID_CHALLENGE)
            assertEquals(0, fixture.signer.calls)
            assertEquals(0, fixture.api.completeCalls)
        }
    }

    @Test
    fun `rejects unsupported challenge version and malformed challenge id`() = runTest {
        Fixture(bindingVersion = 2).expectFailure(DeviceAuthBindingFailure.UNSUPPORTED_VERSION)
        Fixture(challengeId = " ").expectFailure(DeviceAuthBindingFailure.INVALID_CHALLENGE)
    }

    @Test
    fun `rejects wrong signature lengths and signer failure`() = runTest {
        Fixture(signature = ByteArray(63)).expectFailure(DeviceAuthBindingFailure.INVALID_SIGNATURE)
        Fixture(signature = ByteArray(65)).expectFailure(DeviceAuthBindingFailure.INVALID_SIGNATURE)
        Fixture(signerError = IllegalStateException("signing unavailable"))
            .expectFailure(DeviceAuthBindingFailure.SIGNING_FAILED)
    }

    @Test
    fun `rejects account or gateway session changes before completion`() = runTest {
        val didChanged = Fixture()
        didChanged.signer.afterSign = { didChanged.session.did = "did:plc:bob" }
        didChanged.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)

        val sessionChanged = Fixture()
        sessionChanged.signer.afterSign = { sessionChanged.session.session = "session-b" }
        sessionChanged.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)
    }

    @Test
    fun `refuses signer when MLS context switches between begin and sign`() = runTest {
        val fixture = Fixture()
        fixture.api.afterBegin = { fixture.signer.activeDid = "did:plc:bob" }

        fixture.expectFailure(DeviceAuthBindingFailure.SIGNING_FAILED)

        assertEquals(0, fixture.api.completeCalls)
        assertNull(fixture.store.saved)
    }

    @Test
    fun `rejects account switch after completion without persisting status`() = runTest {
        val fixture = Fixture()
        fixture.api.afterComplete = { fixture.session.did = "did:plc:bob" }

        fixture.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)

        assertNull(fixture.store.saved)
    }

    @Test
    fun `rejects direct auth without beginning enrollment`() = runTest {
        val fixture = Fixture()
        fixture.session.gatewaySupported = false

        fixture.expectFailure(DeviceAuthBindingFailure.GATEWAY_REQUIRED)

        assertEquals(0, fixture.api.beginCalls)
    }

    @Test
    fun `rejects missing or mismatched completion output`() = runTest {
        Fixture(complete = null).expectFailure(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
        Fixture(complete = CompleteBinding(OTHER_DEVICE_ID, BOUND_AT, 1))
            .expectFailure(DeviceAuthBindingFailure.BINDING_MISMATCH)
        Fixture(complete = CompleteBinding(DEVICE_ID, BOUND_AT, 2))
            .expectFailure(DeviceAuthBindingFailure.BINDING_MISMATCH)
        Fixture(complete = CompleteBinding(DEVICE_ID, "not-a-date", 1))
            .expectFailure(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
    }

    @Test
    fun `rejects missing server device and malformed begin response`() = runTest {
        Fixture(deviceId = null).expectFailure(DeviceAuthBindingFailure.DEVICE_NOT_FOUND)
        Fixture(begin = null).expectFailure(DeviceAuthBindingFailure.MALFORMED_RESPONSE)
    }

    @Test
    fun `allows only one in flight completion`() = runTest {
        val enteredComplete = CompletableDeferred<Unit>()
        val releaseComplete = CompletableDeferred<Unit>()
        val fixture = Fixture()
        fixture.api.completeGate = suspend {
            enteredComplete.complete(Unit)
            releaseComplete.await()
        }
        val first = async { fixture.subject.bind(USER_DID) }
        enteredComplete.await()

        fixture.expectFailure(DeviceAuthBindingFailure.CONCURRENT_ENROLLMENT)

        releaseComplete.complete(Unit)
        assertEquals(STATUS, first.await())
        assertEquals(1, fixture.api.completeCalls)
    }

    @Test
    fun `cancellation never persists a local authority claim`() = runTest {
        val enteredComplete = CompletableDeferred<Unit>()
        val fixture = Fixture()
        fixture.api.completeGate = suspend {
            enteredComplete.complete(Unit)
            CompletableDeferred<Unit>().await()
        }
        val job = launch { fixture.subject.bind(USER_DID) }
        enteredComplete.await()

        job.cancelAndJoin()

        assertNull(fixture.store.saved)
    }

    @Test
    fun `invalidates restored status before every enrollment attempt`() = runTest {
        val fixture = Fixture(signerError = IllegalStateException("unavailable"))
        fixture.store.saved = DeviceAuthBindingStatus(OTHER_DEVICE_ID, 1, BOUND_AT)

        fixture.expectFailure(DeviceAuthBindingFailure.SIGNING_FAILED)

        assertNull(fixture.store.saved)
        assertEquals(1, fixture.store.clearCalls)
    }

    @Test
    fun `logout between final check and save cannot resurrect status`() = runTest {
        val fixture = Fixture()
        fixture.store.beforeSave = { fixture.store.invalidate() }

        fixture.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)

        assertNull(fixture.store.saved)
    }

    @Test
    fun `revocation between final check and save cannot resurrect status`() = runTest {
        val fixture = Fixture()
        fixture.store.beforeSave = { fixture.store.invalidate() }

        fixture.expectFailure(DeviceAuthBindingFailure.SESSION_CHANGED)

        assertNull(fixture.store.saved)
        assertEquals(1, fixture.api.completeCalls)
    }

    private suspend fun Fixture.expectFailure(expected: DeviceAuthBindingFailure) {
        try {
            subject.bind(USER_DID)
            fail("Expected $expected")
        } catch (error: DeviceAuthBindingException) {
            assertEquals(expected, error.failure)
        }
    }

    private class Fixture(
        challenge: ByteArray = CHALLENGE,
        challengeId: String = CHALLENGE_ID,
        expiresAt: Instant = FUTURE,
        bindingVersion: Int = 1,
        signature: ByteArray = SIGNATURE,
        signerError: Throwable? = null,
        deviceId: String? = DEVICE_ID,
        begin: BeginBinding? = BeginBinding(challengeId, challenge, expiresAt.toString(), bindingVersion),
        complete: CompleteBinding? = CompleteBinding(DEVICE_ID, BOUND_AT, 1),
    ) {
        val api = FakeApi(deviceId, begin, complete)
        val signer = FakeSigner(signature, signerError)
        val session = FakeSession()
        val store = FakeStore()
        val subject = MLSDeviceAuthBinding(api, signer, session, store) { NOW }
    }

    private class FakeApi(
        var deviceId: String?,
        var begin: BeginBinding?,
        var complete: CompleteBinding?,
    ) : DeviceAuthBindingApi {
        var beginCalls = 0
        var completeCalls = 0
        var completedDeviceId: String? = null
        var completedSignature: ByteArray? = null
        var afterBegin: () -> Unit = {}
        var afterComplete: () -> Unit = {}
        var completeGate: suspend () -> Unit = {}

        override suspend fun resolveServerDeviceId(userDid: String): String? = deviceId

        override suspend fun begin(deviceId: String): BeginBinding? {
            beginCalls++
            completedDeviceId = deviceId
            afterBegin()
            return begin
        }

        override suspend fun complete(challengeId: String, signature: ByteArray): CompleteBinding? {
            completeCalls++
            completedSignature = signature
            completeGate()
            afterComplete()
            return complete
        }
    }

    private class FakeSigner(
        private val signature: ByteArray,
        private val error: Throwable?,
    ) : DeviceAuthChallengeSigner {
        var calls = 0
        var received: ByteArray? = null
        var receivedUserDid: String? = null
        var activeDid: String = USER_DID
        var afterSign: () -> Unit = {}

        override fun sign(userDid: String, challenge: ByteArray): ByteArray {
            calls++
            receivedUserDid = userDid
            received = challenge
            error?.let { throw it }
            if (activeDid != userDid) throw IllegalStateException("MLS context changed")
            afterSign()
            return signature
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

        override fun begin(userDid: String): Long {
            generation++
            clearCalls++
            saved = null
            return generation
        }

        override fun saveIfCurrent(
            userDid: String,
            generation: Long,
            status: DeviceAuthBindingStatus,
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
        const val OTHER_DEVICE_ID = "22222222-2222-4222-8222-222222222222"
        const val CHALLENGE_ID = "challenge-id"
        const val BOUND_AT = "2026-07-13T12:00:00Z"
        val NOW: Instant = Instant.parse("2026-07-13T11:00:00Z")
        val FUTURE: Instant = Instant.parse("2026-07-13T11:05:00Z")
        val CHALLENGE = byteArrayOf(0, 1, 2, 3, -1)
        val SIGNATURE = ByteArray(64) { it.toByte() }
        val STATUS = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT)
    }
}
