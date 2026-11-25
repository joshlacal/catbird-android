package blue.catbird.mls

import android.app.Application
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.mls.chatv2.BlockReason
import blue.catbird.mls.chatv2.ChatDeviceIdentityStore
import blue.catbird.mls.chatv2.ChatDeviceSession
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayRequest
import blue.catbird.mls.chatv2.ChatGatewayResponse
import blue.catbird.mls.chatv2.CleanChatCapability
import blue.catbird.mls.chatv2.CleanChatGate
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MLSMutationSigningRestartResilienceTest {

    private companion object {
        const val USER_DID = "did:plc:alice7890123456789012"
        const val OTHER_DID = "did:plc:bob789012345678901234"
        const val SERVER_DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        const val OTHER_SERVER_DEVICE_ID = "22222222-2222-4222-8222-222222222222"
        const val LOCAL_DEVICE_UUID = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        const val BOUND_AT = "2026-10-03T12:00:00Z"
        val TRANSCRIPT = "CATBIRD-CHAT-V2\u0000mutation\u0000sendMessage".encodeToByteArray()
        val PUBLIC_KEY_32 = ByteArray(32) { (it * 3 + 1).toByte() }
        val OTHER_PUBLIC_KEY_32 = ByteArray(32) { (it * 5 + 2).toByte() }
        val SIGNATURE_64 = ByteArray(64) { (it + 5).toByte() }
        const val SERVER_AUTH_GEN = 42L
        const val OTHER_SERVER_AUTH_GEN = 99L
    }

    private fun deriveKeyId(publicKey: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(publicKey),
        )

    private fun createStore(prefsName: String = "test_restart_resilience"): MLSCredentialStore =
        MLSCredentialStore {
            RuntimeEnvironment.getApplication().getSharedPreferences(prefsName, 0)
        }

    private fun createPlatformLayer(
        sessionManager: SessionManager,
        store: MLSCredentialStore,
        mlsClient: MLSClient,
    ): MLSPlatformLayer = MLSPlatformLayer(
        sessionManager = sessionManager,
        conversationDao = mockk(relaxed = true),
        messageDao = mockk(relaxed = true),
        memberDao = mockk(relaxed = true),
        membershipEventDao = mockk(relaxed = true),
        pendingMessageDao = mockk(relaxed = true),
        ownCommitDao = mockk(relaxed = true),
        recoveryStateDao = mockk(relaxed = true),
        sequencerReceiptDao = mockk(relaxed = true),
        atProtoClient = mockk(relaxed = true),
        credentialStore = store,
        authorizedDeviceKeyResolver = mockk(relaxed = true),
        androidDeviceRecordPublisher = mockk(relaxed = true),
        profileRepository = mockk(relaxed = true),
        groupMetadataResolver = mockk(relaxed = true),
        mlsClientProvider = { mlsClient },
    )

    private fun <T> onBackgroundThread(block: () -> T): T {
        var result: T? = null
        var error: Throwable? = null
        val thread = Thread {
            try {
                result = block()
            } catch (t: Throwable) {
                error = t
            }
        }
        thread.start()
        thread.join()
        error?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private class FailingGateway : ChatGatewayClient {
        val callCount = AtomicInteger(0)
        override suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse {
            callCount.incrementAndGet()
            throw AssertionError("No network call should be made during local signing preparation")
        }
    }

    @Test
    fun `authGenerationFor returns persisted server generation`() {
        val store = createStore("store_gen_test")
        store.storeServerAuthGeneration(USER_DID, SERVER_AUTH_GEN)
        store.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)

        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = SERVER_DEVICE_ID
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = FailingGateway(),
            gate = CleanChatGate(),
            serverEnrollmentEvidence = { binding },
            authGenerationFor = { did -> store.getServerAuthGeneration(did) },
            sessionRevisionFor = { "session-rev-1" },
        )

        val signingContext = session.signingContext(USER_DID)
        assertEquals(USER_DID, signingContext.actorDid)
        assertEquals(SERVER_DEVICE_ID, signingContext.deviceId)
        assertEquals(SERVER_AUTH_GEN, signingContext.authGeneration)
    }

    @Test
    fun `signingContext fails closed when server generation is missing`() {
        val store = createStore("store_missing_gen")
        store.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)

        assertNull("Server authGeneration is null when never stored", store.getServerAuthGeneration(USER_DID))

        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = SERVER_DEVICE_ID
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = FailingGateway(),
            gate = CleanChatGate(),
            serverEnrollmentEvidence = { binding },
            authGenerationFor = { did -> store.getServerAuthGeneration(did) },
        )

        val ex = assertThrows(CanonicalChatBindingUnavailableException::class.java) {
            session.signingContext(USER_DID)
        }
        assertEquals("authGeneration", ex.operation)
    }

    @Test
    fun `signingContext fails closed when server generation is zero or negative`() {
        val store = createStore("store_invalid_gen")
        assertThrows(IllegalArgumentException::class.java) {
            store.storeServerAuthGeneration(USER_DID, 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.storeServerAuthGeneration(USER_DID, -5L)
        }

        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = SERVER_DEVICE_ID
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = FailingGateway(),
            gate = CleanChatGate(),
            serverEnrollmentEvidence = { DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT) },
            authGenerationFor = { 0L },
        )

        val ex = assertThrows(CanonicalChatBindingUnavailableException::class.java) {
            session.signingContext(USER_DID)
        }
        assertEquals("authGeneration", ex.operation)

        val authority = buildCleanChatSigningAuthority(
            authenticatedDid = USER_DID,
            userDid = USER_DID,
            transcript = TRANSCRIPT,
            keyId = deriveKeyId(PUBLIC_KEY_32),
            binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT),
            authGeneration = 0L,
            publicKey = PUBLIC_KEY_32,
            sign = { _, _ -> SIGNATURE_64 },
        )
        assertNull("Authority must fail closed when authGeneration is <= 0", authority)
    }

    @Test
    fun `signCleanChatTranscript succeeds with valid server generation and persisted key`() {
        val store = createStore("store_signing_success_test")
        store.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store.storeServerAuthGeneration(USER_DID, SERVER_AUTH_GEN)
        store.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)

        val lifecycleGen = store.begin(USER_DID)
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)
        assertTrue(store.saveIfCurrent(USER_DID, lifecycleGen, binding))

        val mockSessionManager = mockk<SessionManager>()
        every { mockSessionManager.getSession() } returns SessionData(
            did = USER_DID,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gw-1",
            email = null,
            handle = "alice",
        )

        val mockContext = mockk<MlsContext>()
        every { mockContext.signWithIdentityKey(USER_DID, TRANSCRIPT) } returns SIGNATURE_64
        val mockMlsClient = mockk<MLSClient>()
        every { mockMlsClient.getContext() } returns mockContext

        val platformLayer = createPlatformLayer(mockSessionManager, store, mockMlsClient)
        val keyId = deriveKeyId(PUBLIC_KEY_32)
        val authority = onBackgroundThread {
            platformLayer.signCleanChatTranscript(USER_DID, TRANSCRIPT, keyId)
        }

        assertNotNull("Signing authority must be constructed successfully", authority)
        assertArrayEquals(PUBLIC_KEY_32, authority!!.publicKey)
        assertArrayEquals(SIGNATURE_64, authority.signature)
        assertEquals(SERVER_DEVICE_ID, authority.deviceId)
        assertEquals(SERVER_AUTH_GEN, authority.authGeneration)
    }

    @Test
    fun `signCleanChatTranscript fails closed when server generation is missing without fallback to local counter`() {
        val store = createStore("store_no_fallback_test")
        store.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)

        // Advance internal local counter so deviceAuthGeneration is positive (>0)
        val lifecycleGen = store.begin(USER_DID)
        assertTrue("Local deviceAuthGeneration is positive", store.deviceAuthGeneration(USER_DID) > 0L)
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)
        assertTrue(store.saveIfCurrent(USER_DID, lifecycleGen, binding))

        // Confirm serverAuthGeneration is explicitly null
        assertNull(store.getServerAuthGeneration(USER_DID))

        val mockSessionManager = mockk<SessionManager>()
        every { mockSessionManager.getSession() } returns SessionData(
            did = USER_DID,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gw-1",
            email = null,
            handle = "alice",
        )

        val mockContext = mockk<MlsContext>(relaxed = true)
        val mockMlsClient = mockk<MLSClient>()
        every { mockMlsClient.getContext() } returns mockContext

        val platformLayer = createPlatformLayer(mockSessionManager, store, mockMlsClient)
        val keyId = deriveKeyId(PUBLIC_KEY_32)
        val authority = onBackgroundThread {
            platformLayer.signCleanChatTranscript(USER_DID, TRANSCRIPT, keyId)
        }

        assertNull("signCleanChatTranscript must fail closed when serverAuthGeneration is missing", authority)
        io.mockk.verify(exactly = 0) { mockContext.signWithIdentityKey(any(), any()) }
    }

    @Test
    fun `signCleanChatTranscript fails closed on keyId mismatch or non 32 byte public key`() {
        val store = createStore("store_key_mismatch_test")
        store.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store.storeServerAuthGeneration(USER_DID, SERVER_AUTH_GEN)
        val lifecycleGen = store.begin(USER_DID)
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)
        store.saveIfCurrent(USER_DID, lifecycleGen, binding)

        val mockSessionManager = mockk<SessionManager>()
        every { mockSessionManager.getSession() } returns SessionData(
            did = USER_DID,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gw-1",
            email = null,
            handle = "alice",
        )

        val mockContext = mockk<MlsContext>(relaxed = true)
        val mockMlsClient = mockk<MLSClient>()
        every { mockMlsClient.getContext() } returns mockContext

        val platformLayer = createPlatformLayer(mockSessionManager, store, mockMlsClient)

        // 1. Key ID mismatch
        val mismatchedAuthority = onBackgroundThread {
            platformLayer.signCleanChatTranscript(USER_DID, TRANSCRIPT, "wrong-key-id")
        }
        assertNull("Must return null on keyId mismatch", mismatchedAuthority)
        io.mockk.verify(exactly = 0) { mockContext.signWithIdentityKey(any(), any()) }

        // 2. Non-32-byte public key tested against buildCleanChatSigningAuthority directly
        for (invalidSize in listOf(0, 16, 31, 33, 64)) {
            val invalidAuthority = buildCleanChatSigningAuthority(
                authenticatedDid = USER_DID,
                userDid = USER_DID,
                transcript = TRANSCRIPT,
                keyId = deriveKeyId(PUBLIC_KEY_32),
                binding = binding,
                authGeneration = SERVER_AUTH_GEN,
                publicKey = ByteArray(invalidSize),
                sign = { _, _ -> SIGNATURE_64 },
            )
            assertNull("Must fail closed for public key length $invalidSize", invalidAuthority)
        }
    }

    @Test
    fun `cold restart restores immediate mutation signing readiness without network round trips`() {
        val sharedPrefsName = "cold_restart_prefs"

        // -------------------------------------------------------------
        // Phase 1: Prior active session writes state to persistent storage
        // -------------------------------------------------------------
        val initialStore = createStore(sharedPrefsName)
        initialStore.storeDeviceUuid(USER_DID, LOCAL_DEVICE_UUID)
        initialStore.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)
        initialStore.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        initialStore.storeServerAuthGeneration(USER_DID, SERVER_AUTH_GEN)

        val lifecycleGen = initialStore.begin(USER_DID)
        val bindingStatus = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)
        assertTrue(initialStore.saveIfCurrent(USER_DID, lifecycleGen, bindingStatus))

        // -------------------------------------------------------------
        // Phase 2: Process Death Simulation
        // Clear all in-memory singletons and re-instantiate components
        // -------------------------------------------------------------
        val restartedStore = createStore(sharedPrefsName)
        val freshGate = CleanChatGate()
        assertEquals(
            "Fresh gate starts in NOT_YET_EVALUATED on cold start",
            CleanChatCapability.Blocked(BlockReason.NOT_YET_EVALUATED),
            freshGate.capability(),
        )

        val failingGateway = FailingGateway()
        val restartedSession = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? =
                    restartedStore.getServerDeviceId(did) ?: restartedStore.getDeviceUuid(did)
                override fun saveDeviceId(did: String, deviceId: String) =
                    restartedStore.storeDeviceUuid(did, deviceId)
            },
            gateway = failingGateway,
            gate = freshGate,
            serverEnrollmentEvidence = { did -> restartedStore.getDeviceAuthBinding(did) },
            authGenerationFor = { did -> restartedStore.getServerAuthGeneration(did) },
            sessionRevisionFor = { "session-rev-1" },
        )

        val mockSessionManager = mockk<SessionManager>()
        every { mockSessionManager.getSession() } returns SessionData(
            did = USER_DID,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gw-1",
            email = null,
            handle = "alice",
        )

        val mockContext = mockk<MlsContext>()
        every { mockContext.signWithIdentityKey(USER_DID, TRANSCRIPT) } returns SIGNATURE_64
        val mockMlsClient = mockk<MLSClient>()
        every { mockMlsClient.getContext() } returns mockContext

        val restartedPlatformLayer = createPlatformLayer(mockSessionManager, restartedStore, mockMlsClient)

        // -------------------------------------------------------------
        // Phase 3: Immediate Verification on Next Launch
        // -------------------------------------------------------------
        assertTrue("isSendAllowed must become true immediately from persisted evidence", restartedSession.isSendAllowed(USER_DID))
        assertTrue("Gate must transition to capable", freshGate.isCapable())
        assertEquals(CleanChatCapability.Capable(SERVER_DEVICE_ID), freshGate.capability())

        val signingContext = restartedSession.signingContext(USER_DID)
        assertEquals(USER_DID, signingContext.actorDid)
        assertEquals(SERVER_DEVICE_ID, signingContext.deviceId)
        assertEquals(SERVER_AUTH_GEN, signingContext.authGeneration)

        val keyId = deriveKeyId(PUBLIC_KEY_32)
        val authority = onBackgroundThread {
            restartedPlatformLayer.signCleanChatTranscript(USER_DID, TRANSCRIPT, keyId)
        }

        assertNotNull("Signing authority is available immediately on cold restart", authority)
        assertEquals(SERVER_AUTH_GEN, authority!!.authGeneration)
        assertEquals(SERVER_DEVICE_ID, authority.deviceId)
        assertArrayEquals(PUBLIC_KEY_32, authority.publicKey)
        assertArrayEquals(SIGNATURE_64, authority.signature)

        assertEquals("Zero network calls were made during cold restart signing readiness", 0, failingGateway.callCount.get())
    }

    @Test
    fun `multi account isolation preserves distinct server auth generations and keys across restarts`() {
        val sharedPrefsName = "multi_account_restart_prefs"
        val store1 = createStore(sharedPrefsName)

        // Setup Alice
        store1.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store1.storeServerAuthGeneration(USER_DID, SERVER_AUTH_GEN)
        store1.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)

        // Setup Bob
        store1.storeSigningPublicKey(OTHER_DID, OTHER_PUBLIC_KEY_32)
        store1.storeServerAuthGeneration(OTHER_DID, OTHER_SERVER_AUTH_GEN)
        store1.storeServerDeviceId(OTHER_DID, OTHER_SERVER_DEVICE_ID)

        // Simulate restart
        val store2 = createStore(sharedPrefsName)

        // Verify Alice credentials
        assertEquals(SERVER_AUTH_GEN, store2.getServerAuthGeneration(USER_DID))
        assertEquals(SERVER_DEVICE_ID, store2.getServerDeviceId(USER_DID))
        assertArrayEquals(PUBLIC_KEY_32, store2.getSigningPublicKey(USER_DID))

        // Verify Bob credentials
        assertEquals(OTHER_SERVER_AUTH_GEN, store2.getServerAuthGeneration(OTHER_DID))
        assertEquals(OTHER_SERVER_DEVICE_ID, store2.getServerDeviceId(OTHER_DID))
        assertArrayEquals(OTHER_PUBLIC_KEY_32, store2.getSigningPublicKey(OTHER_DID))

        // Clearing Alice does not affect Bob
        store2.clearAll(USER_DID)
        assertNull(store2.getServerAuthGeneration(USER_DID))
        assertNull(store2.getSigningPublicKey(USER_DID))

        assertEquals(OTHER_SERVER_AUTH_GEN, store2.getServerAuthGeneration(OTHER_DID))
        assertEquals(OTHER_SERVER_DEVICE_ID, store2.getServerDeviceId(OTHER_DID))
        assertArrayEquals(OTHER_PUBLIC_KEY_32, store2.getSigningPublicKey(OTHER_DID))
    }

    @Test
    fun `cached authGeneration is refreshed after a server side generation bump or re enroll`() {
        val store = createStore("bump_generation_test")
        store.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store.storeServerDeviceId(USER_DID, SERVER_DEVICE_ID)

        // 1. Initial enrollment with generation 1L
        store.storeServerAuthGeneration(USER_DID, 1L)
        val lifecycleGen = store.begin(USER_DID)
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)
        store.saveIfCurrent(USER_DID, lifecycleGen, binding)

        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = SERVER_DEVICE_ID
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = FailingGateway(),
            gate = CleanChatGate(),
            serverEnrollmentEvidence = { store.getDeviceAuthBinding(it) },
            authGenerationFor = { did -> store.getServerAuthGeneration(did) },
        )

        val mockSessionManager = mockk<SessionManager>()
        every { mockSessionManager.getSession() } returns SessionData(
            did = USER_DID,
            accessToken = "access",
            refreshToken = "refresh",
            gatewaySessionId = "gw-1",
            email = null,
            handle = "alice",
        )

        val mockContext = mockk<MlsContext>()
        every { mockContext.signWithIdentityKey(USER_DID, TRANSCRIPT) } returns SIGNATURE_64
        val mockMlsClient = mockk<MLSClient>()
        every { mockMlsClient.getContext() } returns mockContext

        val platformLayer = createPlatformLayer(mockSessionManager, store, mockMlsClient)
        val keyId = deriveKeyId(PUBLIC_KEY_32)

        // Verify initial generation
        assertEquals(1L, session.signingContext(USER_DID).authGeneration)
        val initialAuthority = onBackgroundThread {
            platformLayer.signCleanChatTranscript(USER_DID, TRANSCRIPT, keyId)
        }
        assertNotNull(initialAuthority)
        assertEquals(1L, initialAuthority!!.authGeneration)

        // 2. Server rotates / re-enrolls and bumps generation to 2L
        store.storeServerAuthGeneration(USER_DID, 2L)

        // Verify updated generation is immediately observed without stale cache
        assertEquals(2L, session.signingContext(USER_DID).authGeneration)
        val bumpedAuthority = onBackgroundThread {
            platformLayer.signCleanChatTranscript(USER_DID, TRANSCRIPT, keyId)
        }
        assertNotNull(bumpedAuthority)
        assertEquals(2L, bumpedAuthority!!.authGeneration)
    }

    @Test
    fun `terminal revocation survives cold restart and fails closed against mutation signing`() {
        val sharedPrefsName = "revocation_restart_prefs"
        val store = createStore(sharedPrefsName)
        store.storeSigningPublicKey(USER_DID, PUBLIC_KEY_32)
        store.storeServerAuthGeneration(USER_DID, SERVER_AUTH_GEN)

        // Clear binding to simulate server revocation cleanup
        store.clearDeviceAuthBinding(USER_DID, SERVER_DEVICE_ID)

        val freshGate = CleanChatGate()
        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = SERVER_DEVICE_ID
                override fun saveDeviceId(did: String, deviceId: String) = Unit
            },
            gateway = FailingGateway(),
            gate = freshGate,
            serverEnrollmentEvidence = { did -> store.getDeviceAuthBinding(did) },
            authGenerationFor = { did -> store.getServerAuthGeneration(did) },
        )

        assertFalse("Revoked device cannot send", session.isSendAllowed(USER_DID))
        assertEquals(CleanChatCapability.Blocked(BlockReason.DEVICE_NOT_ENROLLED), freshGate.capability())

        assertThrows(CanonicalChatBindingUnavailableException::class.java) {
            session.signingContext(USER_DID)
        }
    }

    @Test
    fun `mutation signing refuses wrong account context before invoking signer`() {
        val binding = DeviceAuthBindingStatus(SERVER_DEVICE_ID, 1, BOUND_AT)
        var signCalled = false

        val authority = buildCleanChatSigningAuthority(
            authenticatedDid = OTHER_DID, // Mismatched DID!
            userDid = USER_DID,
            transcript = TRANSCRIPT,
            keyId = deriveKeyId(PUBLIC_KEY_32),
            binding = binding,
            authGeneration = SERVER_AUTH_GEN,
            publicKey = PUBLIC_KEY_32,
            sign = { _, _ -> signCalled = true; SIGNATURE_64 },
        )

        assertNull("Must refuse to sign for non-matching authenticated DID", authority)
        assertFalse("Signer closure must not be invoked", signCalled)
    }
}
