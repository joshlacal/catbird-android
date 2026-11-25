package blue.catbird.mls

import android.app.Application
import blue.catbird.mls.chatv2.ChatDeviceIdentityStore
import blue.catbird.mls.chatv2.ChatDeviceSession
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayResponse
import blue.catbird.mls.chatv2.CleanChatGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MLSCredentialStoreDeviceAuthTest {
    @Test
    fun `persists only non-secret binding status and revocation invalidates generation`() {
        val store = testStore()
        val status = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT)

        val generation = store.begin(USER_DID)
        assertEquals(true, store.saveIfCurrent(USER_DID, generation, status))
        assertEquals(status, store.getDeviceAuthBinding(USER_DID))

        store.clearDeviceAuthBinding(USER_DID, OTHER_DEVICE_ID)
        assertNull(store.getDeviceAuthBinding(USER_DID))
        assertEquals(false, store.saveIfCurrent(USER_DID, generation, status))
    }

    @Test
    fun `logout credential cleanup removes binding status`() {
        val store = testStore()
        val status = DeviceAuthBindingStatus(DEVICE_ID, 1, BOUND_AT)
        val generation = store.begin(USER_DID)
        assertEquals(true, store.saveIfCurrent(USER_DID, generation, status))

        store.clearAll(USER_DID)

        assertNull(store.getDeviceAuthBinding(USER_DID))
        assertEquals(false, store.saveIfCurrent(USER_DID, generation, status))
    }

    @Test
    fun `event stream cursor persists and is cleared on clearEventStreamCursor and clearAll`() {
        val store = testStore()
        assertNull(store.getEventStreamCursor(USER_DID))

        store.saveEventStreamCursor(USER_DID, "cursor-12345")
        assertEquals("cursor-12345", store.getEventStreamCursor(USER_DID))

        store.clearEventStreamCursor(USER_DID)
        assertNull(store.getEventStreamCursor(USER_DID))

        store.saveEventStreamCursor(USER_DID, "cursor-67890")
        assertEquals("cursor-67890", store.getEventStreamCursor(USER_DID))

        store.clearAll(USER_DID)
        assertNull(store.getEventStreamCursor(USER_DID))
    }

    @Test
    fun `server device and public signer remain separate from local and durable key blobs`() {
        val store = testStore()
        val publicKey = ByteArray(32) { it.toByte() }
        val durableKey = ByteArray(64) { (it + 1).toByte() }

        store.storeDeviceUuid(USER_DID, LOCAL_DEVICE_ID)
        store.storeServerDeviceId(USER_DID, DEVICE_ID)
        store.storeSigningPublicKey(USER_DID, publicKey)
        store.storeSigningKey(USER_DID, durableKey)

        assertEquals(LOCAL_DEVICE_ID, store.getDeviceUuid(USER_DID))
        assertEquals(DEVICE_ID, store.getServerDeviceId(USER_DID))
        assertEquals(publicKey.toList(), store.getSigningPublicKey(USER_DID)?.toList())
        assertEquals(durableKey.toList(), store.getSigningKey(USER_DID)?.toList())
    }

    @Test
    fun `orchestrator callback routes authoritative device id to device uuid and server slots`() {
        val store = testStore()

        // The Rust orchestrator's store_device_uuid callback delivers the authoritative
        // device id and persists it to both KEY_DEVICE_UUID and KEY_SERVER_DEVICE_ID.
        store.storeOrchestratorDeviceId(USER_DID, DEVICE_ID)

        assertEquals(DEVICE_ID, store.getDeviceUuid(USER_DID))
        assertEquals(DEVICE_ID, store.getServerDeviceId(USER_DID))
    }

    @Test
    fun `registration callback then listDevices resolution feeds signed preparation`() {
        val store = testStore()
        val serverDeviceId = DEVICE_ID

        // This is the Rust callback after registerDevice: authoritative device ID
        // is stored in both slots.
        store.storeOrchestratorDeviceId(USER_DID, serverDeviceId)
        assertEquals(serverDeviceId, store.getDeviceUuid(USER_DID))
        assertEquals(serverDeviceId, store.getServerDeviceId(USER_DID))

        val resolved = resolveServerDeviceId(
            serverDeviceId,
            listOf(ServerDeviceRecord(serverDeviceId, serverDeviceId)),
        )
        assertEquals(serverDeviceId, resolved)
        val session = ChatDeviceSession(
            identityStore = object : ChatDeviceIdentityStore {
                override fun deviceIdFor(did: String): String? = store.getDeviceUuid(did)
                override fun saveDeviceId(did: String, deviceId: String) = store.storeDeviceUuid(did, deviceId)
                override fun observedJktFor(did: String): String? = store.getDeviceAuthBinding(did)?.dpopJkt
                override fun saveObservedJkt(did: String, jkt: String) = store.saveObservedDeviceAuthJkt(did, jkt)
            },
            gateway = object : ChatGatewayClient {
                override suspend fun call(request: blue.catbird.mls.chatv2.ChatGatewayRequest) =
                    ChatGatewayResponse(200, emptyMap(), "{}")
            },
            gate = CleanChatGate(),
            serverEnrollmentEvidence = {
                resolved?.let { DeviceAuthBindingStatus(it, 1, BOUND_AT, "thumb-a") }
            },
            authGenerationFor = { 3L },
            sessionRevisionFor = { "session-a" },
        )
        val request = session.beginRequest(USER_DID, forMutation = true)
        session.observe(
            ChatGatewayResponse(200, mapOf("x-catbird-chat-dpop-jkt" to "thumb-a"), "{}"),
            request,
        )
        assertTrue(session.isSendAllowed(USER_DID))
        assertEquals(serverDeviceId, session.signingContext(USER_DID).deviceId)
    }

    @Test
    fun `storeSigningPublicKey requires exactly 32 bytes and rejects other lengths`() {
        val store = testStore()
        for (invalidSize in listOf(0, 16, 31, 33, 64)) {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                store.storeSigningPublicKey(USER_DID, ByteArray(invalidSize))
            }
        }
        val validKey = ByteArray(32) { it.toByte() }
        store.storeSigningPublicKey(USER_DID, validKey)
        org.junit.Assert.assertArrayEquals(validKey, store.getSigningPublicKey(USER_DID))
    }

    @Test
    fun `signing public key persists across store instances and isolates between accounts`() {
        val store = testStore()
        val keyAlice = ByteArray(32) { 0xAA.toByte() }
        val keyBob = ByteArray(32) { 0xBB.toByte() }
        val userBob = "did:plc:bob"

        store.storeSigningPublicKey(USER_DID, keyAlice)
        store.storeSigningPublicKey(userBob, keyBob)

        org.junit.Assert.assertArrayEquals(keyAlice, store.getSigningPublicKey(USER_DID))
        org.junit.Assert.assertArrayEquals(keyBob, store.getSigningPublicKey(userBob))
        assertNull(store.getSigningPublicKey("did:plc:charlie"))
    }

    @Test
    fun `deleteSigningKey and clearAll purge signing public key from store`() {
        val store = testStore()
        val keyAlice = ByteArray(32) { 0xAA.toByte() }
        val keyBob = ByteArray(32) { 0xBB.toByte() }
        val userBob = "did:plc:bob"

        store.storeSigningPublicKey(USER_DID, keyAlice)
        store.storeSigningPublicKey(userBob, keyBob)

        store.deleteSigningKey(USER_DID)
        assertNull(store.getSigningPublicKey(USER_DID))
        org.junit.Assert.assertArrayEquals(keyBob, store.getSigningPublicKey(userBob))

        store.clearAll(userBob)
        assertNull(store.getSigningPublicKey(userBob))
    }

    @Test
    fun `storeServerAuthGeneration persists positive Long, rejects non-positive, and clears on clearAll`() {
        val store = testStore()
        assertNull(store.getServerAuthGeneration(USER_DID))

        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.storeServerAuthGeneration(USER_DID, 0L)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.storeServerAuthGeneration(USER_DID, -1L)
        }

        store.storeServerAuthGeneration(USER_DID, 42L)
        assertEquals(42L, store.getServerAuthGeneration(USER_DID))

        store.clearAll(USER_DID)
        assertNull(store.getServerAuthGeneration(USER_DID))
    }

    @Test
    fun `storeDeviceRecordPublished persists and matches valid 32-byte key`() {
        val store = testStore()
        val key = ByteArray(32) { (it + 5).toByte() }
        assertFalse(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))

        store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, key)
        assertTrue(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))
    }

    @Test
    fun `isDeviceRecordPublished returns false on deviceId mismatch, key mismatch, or wrong user`() {
        val store = testStore()
        val key1 = ByteArray(32) { 1 }
        val key2 = ByteArray(32) { 2 }

        store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, key1)

        assertTrue(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key1))
        assertFalse(store.isDeviceRecordPublished(USER_DID, OTHER_DEVICE_ID, key1))
        assertFalse(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key2))
        assertFalse(store.isDeviceRecordPublished("did:plc:bob", DEVICE_ID, key1))
    }

    @Test
    fun `storeDeviceRecordPublished rejects blank deviceId or invalid key length`() {
        val store = testStore()
        val validKey = ByteArray(32) { 1 }

        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.storeDeviceRecordPublished(USER_DID, "", validKey)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.storeDeviceRecordPublished(USER_DID, "   ", validKey)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, ByteArray(31))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, ByteArray(33))
        }
    }

    @Test
    fun `clearDeviceRecordPublished and clearAll remove published record state`() {
        val store = testStore()
        val key = ByteArray(32) { 9 }

        store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, key)
        assertTrue(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))

        store.clearDeviceRecordPublished(USER_DID)
        assertFalse(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))

        store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, key)
        assertTrue(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))

        store.clearAll(USER_DID)
        assertFalse(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))
    }

    @Test
    fun `enrollment keeps an established local UUID while recording server device ID`() {
        val store = testStore()
        store.storeDeviceUuid(USER_DID, LOCAL_DEVICE_ID)
        store.storeOrchestratorDeviceId(USER_DID, DEVICE_ID)
        assertEquals(LOCAL_DEVICE_ID, store.getDeviceUuid(USER_DID))
        assertEquals(DEVICE_ID, store.getServerDeviceId(USER_DID))
    }

    @Test
    fun `stale revision cannot change or observe new device metadata`() {
        val store = testStore()
        val key = ByteArray(32) { 7 }
        val revision = MLSStorageCoordinator.currentRevision(USER_DID)
        val obsolete = revision - 1L

        store.storeServerAuthGeneration(USER_DID, 10L, revision)
        store.storeDeviceRecordPublished(USER_DID, DEVICE_ID, key, revision)
        org.junit.Assert.assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            store.storeServerAuthGeneration(USER_DID, 20L, obsolete)
        }
        org.junit.Assert.assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            store.storeDeviceRecordPublished(USER_DID, OTHER_DEVICE_ID, key, obsolete)
        }
        store.clearDeviceRecordPublished(USER_DID, obsolete)
        org.junit.Assert.assertThrows(MLSStorageInitializationException.UnreadableState::class.java) {
            store.clearAll(USER_DID, obsolete)
        }
        assertNull(store.getServerAuthGeneration(USER_DID, obsolete))
        assertFalse(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key, obsolete))
        assertEquals(10L, store.getServerAuthGeneration(USER_DID, revision))
        assertTrue(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key, revision))

        store.resetCredentials(USER_DID)
        assertNull(store.getServerAuthGeneration(USER_DID))
        assertFalse(store.isDeviceRecordPublished(USER_DID, DEVICE_ID, key))
    }

    private fun testStore(): MLSCredentialStore = MLSCredentialStore(
        prefsProvider = { _: String ->
            RuntimeEnvironment.getApplication().getSharedPreferences("test_mls_binding", 0)
        }
    )

    private companion object {
        const val USER_DID = "did:plc:alice"
        const val LOCAL_DEVICE_ID = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        const val DEVICE_ID = "11111111-1111-4111-8111-111111111111"
        const val OTHER_DEVICE_ID = "22222222-2222-4222-8222-222222222222"
        const val BOUND_AT = "2026-07-13T12:00:00Z"
    }
}
