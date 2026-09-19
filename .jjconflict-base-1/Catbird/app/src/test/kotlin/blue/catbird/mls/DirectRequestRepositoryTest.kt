package blue.catbird.mls

import android.app.Application
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.di.DatabaseProvider
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DirectRequestRepositoryTest {
    @Test fun `account switch during publish preserves frozen old intent and never writes into new owner`() = runTest {
        val account = MutableStateFlow<String?>("did:plc:alice")
        val accounts = mockk<AccountManager> { every { currentDid } returns account }
        val first = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val second = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val databases = mockk<DatabaseProvider> {
            every { getDatabase("did:plc:alice") } returns first
            every { getDatabase("did:plc:bob") } returns second
        }
        val bridge = mockk<CatbirdClientBridge>()
        val client = mockk<MLSClient> { every { requestBridgeFor("did:plc:alice") } returns bridge }
        every { bridge.startDirectRequest(any()) } answers {
            account.value = "did:plc:bob"
            DirectRequestOutcome.RequestSent("conversation", "first-message", "request")
        }
        val repository = DirectRequestRepository(accounts, databases, client, UnconfinedTestDispatcher(testScheduler))
        try {
            repository.createDraft("did:plc:recipient", "draft")
            repository.editDraft("draft", "Keep exactly this content")
            assertTrue(runCatching { repository.send("draft") }.exceptionOrNull() is IllegalStateException)
            val old = first.directRequestDao().draft("did:plc:alice", "draft")!!
            assertEquals("unknown", old.phase)
            assertEquals("Keep exactly this content", old.text)
            assertNull(second.directRequestDao().draft("did:plc:bob", "draft"))
            assertNull(second.directRequestDao().view("did:plc:bob", "conversation"))
        } finally { first.close(); second.close() }
    }
    @Test fun `sibling acceptance projects original introduction once and stale pending cannot revive it`() = runTest {
        val owner = "did:plc:alice"
        val peer = "did:plc:bob"
        val cid = "conversation"
        val accounts = mockk<AccountManager> { every { currentDid } returns MutableStateFlow<String?>(owner) }
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val databases = mockk<DatabaseProvider> { every { getDatabase(owner) } returns db }
        val bridge = mockk<CatbirdClientBridge>()
        val crypto = mockk<MlsContext> {
            every { encryptMessagePayload(cid, any()) } returns byteArrayOf(8, 9, 10)
            every { computeMessageHmac(cid, any(), "first-message", any()) } returns ByteArray(32) { 1 }
        }
        val client = mockk<MLSClient> {
            every { requestBridgeFor(owner) } returns bridge
            every { requestContextFor(owner) } returns crypto
        }
        val metadata = RequestIntroductionMetadata(peer, "sender-device", "2026-09-19T10:11:12.000Z", 0uL, 1uL)
        val accepted = DirectRequestView(metadata, cid, "first-message", RequestConsent.ACCEPTED,
            RequestCrypto.READY, RequestPreview.Ready("Original introduction", null),
            RequestCapabilities(true, false, true, true, true, true), 3uL, 1uL)
        val repository = DirectRequestRepository(accounts, databases, client, UnconfinedTestDispatcher(testScheduler))
        try {
            db.conversationDao().insertConversation(blue.catbird.data.local.db.entity.ConversationEntity(
                conversationID = cid, currentUserDID = owner, groupId = ByteArray(32), epoch = 0,
                createdAt = java.util.Date(0), updatedAt = java.util.Date(0)))
            every { bridge.listDirectRequestViews() } returns listOf(accepted)
            repository.hydrate()
            repository.hydrate()
            val message = requireNotNull(db.messageDao().getMessage("first-message"))
            assertEquals(peer, message.senderDID)
            assertEquals(java.time.Instant.parse(metadata.receivedAt).toEpochMilli(), message.sentAt.time)
            assertEquals(0L, message.epoch)
            assertEquals(1L, message.sequenceNumber)
            assertNull(message.plaintext)
            assertArrayEquals(byteArrayOf(8, 9, 10), message.payloadEncrypted)
            assertEquals(1, db.messageDao().getMessageCount(cid))
            verify(exactly = 1) { crypto.encryptMessagePayload(cid, any()) }
            every { bridge.listDirectRequestViews() } returns listOf(accepted.copy(consent = RequestConsent.INCOMING_PENDING,
                stateVersion = 2uL, capabilities = RequestCapabilities(true, true, true, false, false, false)))
            repository.hydrate()
            assertEquals("ACCEPTED", db.directRequestDao().view(owner, cid)?.consent)
            assertEquals(3L, db.directRequestDao().view(owner, cid)?.stateVersion)
        } finally { db.close() }
    }

}
