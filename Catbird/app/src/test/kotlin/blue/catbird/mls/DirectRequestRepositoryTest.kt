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
        val client = mockk<MLSClient> {
            every { requestBridgeFor("did:plc:alice") } returns bridge
            every { captureAccountOperation("did:plc:alice") } returns testMlsAccountOperation("did:plc:alice", bridge) {
                check(account.value == "did:plc:alice")
            }
        }
        every { bridge.startDirectRequest(any()) } answers {
            account.value = "did:plc:bob"
            DirectRequestOutcome.RequestSent("conversation", "first-message", "request")
        }
        val repository = DirectRequestRepository(accounts, databases, client, UnconfinedTestDispatcher(testScheduler))
        try {
            repository.createDraft("did:plc:recipient", "draft")
            repository.editDraft("draft", "Keep exactly this content")
            assertTrue(runCatching { repository.send("draft") }.isFailure)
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
            every { captureAccountOperation(owner) } returns testMlsAccountOperation(owner, bridge, context = crypto)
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

    @Test fun `existing direct invitation note needs explicit send and unknown attempt cannot be retried`() = runTest {
        val owner = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
        val peer = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
        val group = "11111111-1111-4111-9111-111111111111"
        val direct = "44444444-4444-4444-9444-444444444444"
        val reference = GroupInvitationReference("did:web:chat.catbird.blue", group,
            "22222222-2222-4222-9222-222222222222", owner, "33333333-3333-4333-9333-333333333333", peer)
        val accounts = mockk<AccountManager> { every { currentDid } returns MutableStateFlow<String?>(owner) }
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
        val databases = mockk<DatabaseProvider> { every { getDatabase(owner) } returns db }
        val bridge = mockk<CatbirdClientBridge> {
            every { getGroupInvitationReference(group, peer) } returns reference
            every { startDirectRequest(any()) } returns DirectRequestOutcome.ExistingDirect(direct, false)
        }
        val orchestrator = mockk<OrchestratorBridge> {
            every { ensureConversationReady(direct) } returns FfiConversationReadyResult(FfiConversationRecoveryState.HEALTHY, 0uL, true)
            every { sendPayloadResultJson(direct, any()) } throws java.io.IOException("Unknown transport outcome")
        }
        val client = mockk<MLSClient> {
            every { requestBridgeFor(owner) } returns bridge
            every { requestOrchestratorFor(owner) } returns orchestrator
            every { captureAccountOperation(owner) } returns testMlsAccountOperation(owner, bridge, orchestrator)
        }
        val repository = DirectRequestRepository(accounts, databases, client, UnconfinedTestDispatcher(testScheduler))
        try {
            val draft = repository.createInvitationDraft(group, peer)
            repository.editDraft(draft.draftID, "Join our group")
            assertTrue(repository.send(draft.draftID) is DirectRequestOutcome.ExistingDirect)
            verify(exactly = 0) { orchestrator.sendPayloadResultJson(any(), any()) }
            assertEquals("existing", repository.draft(draft.draftID)?.phase)
            assertTrue(runCatching { repository.sendInvitationNote(draft.draftID) }.isFailure)
            assertEquals("noteUnknown", repository.draft(draft.draftID)?.phase)
            // Neither explicit note retry nor the request retry API may reopen an unknown note.
            assertTrue(runCatching { repository.sendInvitationNote(draft.draftID) }.isFailure)
            assertTrue(runCatching { repository.send(draft.draftID) }.isFailure)
            verify(exactly = 1) { orchestrator.sendPayloadResultJson(direct, invitationNotePayload("Join our group", reference)) }
            verify(exactly = 1) { bridge.getGroupInvitationReference(group, peer) }
            verify(exactly = 1) { bridge.startDirectRequest(match { it.invitation == reference }) }
        } finally { db.close() }
    }

    @Test fun `same account runtime replacement after native hydration prevents queued Room projection`() {
        val owner = "did:plc:alice"
        val generation = java.util.concurrent.atomic.AtomicLong(1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val pauseNext = java.util.concurrent.atomic.AtomicBoolean(true)
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java)
            .setTransactionExecutor { command -> executor.execute {
                if (pauseNext.compareAndSet(true, false)) {
                    entered.countDown()
                    check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
                command.run()
            } }.build()
        val accounts = mockk<AccountManager> { every { currentDid } returns MutableStateFlow<String?>(owner) }
        val databases = mockk<DatabaseProvider> { every { getDatabase(owner) } returns db }
        val view = DirectRequestView(null, "conversation", "first-message", RequestConsent.INCOMING_PENDING,
            RequestCrypto.READY, RequestPreview.Ready("Old runtime content", null),
            RequestCapabilities(true, true, true, false, false, false), 1uL, 1uL)
        val bridge = mockk<CatbirdClientBridge> { every { listDirectRequestViews() } returns listOf(view) }
        val operation = testMlsAccountOperation(owner, bridge) { check(generation.get() == 1L) }
        val client = mockk<MLSClient> {
            every { requestBridgeFor(owner) } returns bridge
            every { captureAccountOperation(owner) } returns operation
        }
        val repository = DirectRequestRepository(accounts, databases, client, kotlinx.coroutines.Dispatchers.IO)
        val task = java.util.concurrent.FutureTask { kotlinx.coroutines.runBlocking { repository.hydrate() } }
        val worker = Thread(task, "queued-request-projection")
        try {
            worker.start()
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            verify(exactly = 1) { bridge.listDirectRequestViews() }
            generation.incrementAndGet()
            resume.countDown()
            val failure = runCatching { task.get(5, java.util.concurrent.TimeUnit.SECONDS) }.exceptionOrNull()
            assertTrue(failure?.cause is OrchestratorBridgeException.NotAuthenticated)
            kotlinx.coroutines.runBlocking { assertNull(db.directRequestDao().view(owner, "conversation")) }
        } finally { resume.countDown(); worker.join(5_000); db.close(); executor.shutdownNow() }
    }

}
