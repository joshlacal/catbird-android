package blue.catbird.mls

import android.os.Build
import androidx.room.Room
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.auth.SessionData
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MembershipEventDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.RecoveryStateDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.mockk
import io.mockk.every
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date
import javax.inject.Provider

/**
 * WS-5 E7 persistence: the seven new `OrchestratorStorageCallback` methods on
 * [MLSPlatformLayer] must write through to a REAL Room database and read back
 * exactly what was written (rejoin backoff, the global rejoin stamp, and
 * pending local-delete intents survive process restart on the Rust side's
 * startup hydration path).
 *
 * Uses an in-memory [MLSDatabase] with the real [RecoveryStateDao] so the
 * FFI <-> entity mapping (UInt/Int, nullable Long) is exercised end to end,
 * not just mock-verified.
 */
// application = Application::class keeps Robolectric from instantiating the
// real Hilt CatbirdApplication, whose onCreate now reaches SessionManager →
// AndroidKeyStore (unavailable on the JVM) since the MLS lifecycle reconnect.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSPlatformLayerRecoveryPersistenceTest {

    private lateinit var db: MLSDatabase
    private lateinit var recoveryStateDao: RecoveryStateDao
    private lateinit var layer: MLSPlatformLayer
    private lateinit var sessionManager: SessionManager

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MLSDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        recoveryStateDao = db.recoveryStateDao()
        sessionManager = mockk()
        every { sessionManager.getSession() } returns session("did:plc:test")
        layer = newLayer()
    }

    private fun newLayer() = MLSPlatformLayer(
        sessionManager = sessionManager,
        conversationDao = db.conversationDao(),
        messageDao = mockk<MessageDao>(relaxed = true),
        memberDao = mockk<MemberDao>(relaxed = true),
        membershipEventDao = mockk<MembershipEventDao>(relaxed = true),
        pendingMessageDao = db.pendingMessageDao(),
        ownCommitDao = mockk<OwnCommitDao>(relaxed = true),
        recoveryStateDao = recoveryStateDao,
        atProtoClient = mockk<ATProtoClient>(relaxed = true),
        credentialStore = mockk<MLSCredentialStore>(relaxed = true),
        profileRepository = mockk<ProfileRepository>(relaxed = true),
        groupMetadataResolver = mockk<MLSGroupMetadataResolver>(relaxed = true),
        mlsClientProvider = Provider { mockk<MLSClient>(relaxed = true) },
    )

    @After
    fun tearDown() {
        db.close()
    }

    // Real Rust callbacks arrive on FFI background threads; the debug
    // main-thread guard (assertMlsCallbackNotMainThread) throws if we invoke
    // from the Robolectric main thread, so hop off it for every call.
    private suspend fun <T> offMain(block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private suspend fun insertConversation(id: String = "convo-1") {
        db.conversationDao().insertConversation(
            ConversationEntity(
                conversationID = id,
                currentUserDID = "did:plc:test",
                groupId = byteArrayOf(1, 2, 3),
                epoch = 7,
                createdAt = Date(100L),
                updatedAt = Date(100L),
            ),
        )
    }

    private fun session(did: String) = SessionData(
        did = did,
        accessToken = "access",
        refreshToken = "refresh",
        gatewaySessionId = null,
        email = null,
        handle = null,
    )

    @Test
    fun `reset and quarantine state round-trip without dropping security metadata`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }
        assertEquals(
            FfiConversationState("RESET_PENDING", "aabbcc", 4, 123_456L, null, null),
            offMain { layer.getConversationState("convo-1") },
        )
        offMain { layer.markQuarantined("convo-1", "peer_bad_commit", 234_567L) }
        // Reconstruct the callback adapter over the same Room database to
        // prove restart hydration preserves both overlapping states.
        layer = newLayer()
        assertEquals(
            FfiConversationState("QUARANTINED", "aabbcc", 4, 123_456L, "peer_bad_commit", 234_567L),
            offMain { layer.getConversationState("convo-1") },
        )
        offMain { layer.clearQuarantine("convo-1") }
        assertEquals(
            FfiConversationState("RESET_PENDING", "aabbcc", 4, 123_456L, null, null),
            offMain { layer.getConversationState("convo-1") },
        )
        offMain { layer.clearResetPending("convo-1") }
        assertEquals(
            FfiConversationState("ACTIVE", null, null, null, null, null),
            offMain { layer.getConversationState("convo-1") },
        )
    }

    @Test
    fun `quarantine then reset retains reset until quarantine clears`() = runTest {
        insertConversation()
        offMain {
            layer.markQuarantined("convo-1", "peer_bad_commit", 234_567L)
            layer.markResetPending("convo-1", "aabbcc", 4, 123_456L)
        }
        layer = newLayer()
        assertEquals(
            FfiConversationState("QUARANTINED", "aabbcc", 4, 123_456L, "peer_bad_commit", 234_567L),
            offMain { layer.getConversationState("convo-1") },
        )
        offMain { layer.clearQuarantine("convo-1") }
        assertEquals("RESET_PENDING", offMain { layer.getConversationState("convo-1") }?.state)
        offMain { layer.clearResetPending("convo-1") }
        assertEquals("ACTIVE", offMain { layer.getConversationState("convo-1") }?.state)
    }

    @Test
    fun `pending message protection is durable and removal reports whether it existed`() = runTest {
        insertConversation()
        offMain { layer.storePendingMessage("convo-1", "message-1") }
        assertTrue(offMain { layer.removePendingMessage("message-1") })
        assertTrue(!offMain { layer.removePendingMessage("message-1") })
    }

    @Test
    fun `sequencer receipts round-trip all fields and filter by epoch`() = runTest {
        insertConversation()
        val old = FfiSequencerReceipt(
            "convo-1", 7, byteArrayOf(1, 2), "did:web:sequencer.example", 111L, byteArrayOf(3, 4),
        )
        val current = old.copy(epoch = 8, commitHash = byteArrayOf(5), signature = byteArrayOf(6))
        offMain {
            layer.storeSequencerReceipt(old)
            layer.storeSequencerReceipt(current)
        }
        val receipts = offMain { layer.getSequencerReceipts("convo-1", 8) }
        assertEquals(1, receipts.size)
        assertEquals(current.convoId, receipts.single().convoId)
        assertEquals(current.epoch, receipts.single().epoch)
        assertTrue(current.commitHash.contentEquals(receipts.single().commitHash))
        assertEquals(current.sequencerDid, receipts.single().sequencerDid)
        assertEquals(current.issuedAt, receipts.single().issuedAt)
        assertTrue(current.signature.contentEquals(receipts.single().signature))
        offMain { layer.clearSequencerReceipts("convo-1") }
        assertTrue(offMain { layer.getSequencerReceipts("convo-1", null) }.isEmpty())
    }

    @Test
    fun `security state cannot be read or cleared by another account sharing a conversation id`() = runTest {
        insertConversation()
        val receipt = FfiSequencerReceipt(
            "convo-1", 7, byteArrayOf(1), "did:web:sequencer.example", 111L, byteArrayOf(2),
        )
        offMain {
            layer.markResetPending("convo-1", "aabbcc", 4, 123L)
            layer.markQuarantined("convo-1", "peer_bad_commit", 456L)
            layer.storePendingMessage("convo-1", "message-1")
            layer.storeSequencerReceipt(receipt)
        }

        every { sessionManager.getSession() } returns session("did:plc:other")
        assertNull(offMain { layer.getConversationState("convo-1") })
        assertTrue(!offMain { layer.removePendingMessage("message-1") })
        assertThrowsTenantMismatch { layer.getSequencerReceipts("convo-1", null) }
        assertThrowsTenantMismatch { layer.clearResetPending("convo-1") }
        assertThrowsTenantMismatch { layer.clearQuarantine("convo-1") }

        every { sessionManager.getSession() } returns session("did:plc:test")
        assertEquals("QUARANTINED", offMain { layer.getConversationState("convo-1") }?.state)
        assertTrue(offMain { layer.removePendingMessage("message-1") })
        assertEquals(1, offMain { layer.getSequencerReceipts("convo-1", null) }.size)
    }

    private suspend fun assertThrowsTenantMismatch(block: () -> Unit) {
        val error = runCatching { offMain(block) }.exceptionOrNull()
        assertTrue(error is OrchestratorBridgeException.Api)
    }

    @Test
    fun `empty state when nothing was ever written`() = runTest {
        val state = offMain { layer.getRecoveryState() }
        assertTrue(state.entries.isEmpty())
        assertNull(state.lastGlobalRejoinAttemptAtMs)
        assertTrue(offMain { layer.listPendingLocalDeletes() }.isEmpty())
    }

    @Test
    fun `setRecoveryBackoff round-trips through getRecoveryState`() = runTest {
        val entry = FfiPersistedRecoveryBackoff(
            conversationId = "convo-1",
            failedRejoinCount = 3u,
            lastAttemptAtMs = 1_700_000_111_000L,
            quarantinedUntilMs = 1_700_000_999_000L,
        )
        offMain { layer.setRecoveryBackoff(entry) }

        val state = offMain { layer.getRecoveryState() }
        assertEquals(1, state.entries.size)
        assertEquals(entry, state.entries[0])
    }

    @Test
    fun `setRecoveryBackoff upserts existing row and preserves null quarantine`() = runTest {
        offMain {
            layer.setRecoveryBackoff(
                FfiPersistedRecoveryBackoff(
                    conversationId = "convo-1",
                    failedRejoinCount = 1u,
                    lastAttemptAtMs = 100L,
                    quarantinedUntilMs = 12345L,
                ),
            )
            layer.setRecoveryBackoff(
                FfiPersistedRecoveryBackoff(
                    conversationId = "convo-1",
                    failedRejoinCount = 2u,
                    lastAttemptAtMs = 200L,
                    quarantinedUntilMs = null,
                ),
            )
        }

        val state = offMain { layer.getRecoveryState() }
        assertEquals(1, state.entries.size)
        assertEquals(2u, state.entries[0].failedRejoinCount)
        assertEquals(200L, state.entries[0].lastAttemptAtMs)
        assertNull(state.entries[0].quarantinedUntilMs)
    }

    @Test
    fun `clearRecoveryBackoff removes only the targeted conversation`() = runTest {
        offMain {
            layer.setRecoveryBackoff(
                FfiPersistedRecoveryBackoff("convo-1", 1u, 100L, null),
            )
            layer.setRecoveryBackoff(
                FfiPersistedRecoveryBackoff("convo-2", 4u, 400L, 999L),
            )
            layer.clearRecoveryBackoff("convo-1")
        }

        val state = offMain { layer.getRecoveryState() }
        assertEquals(listOf("convo-2"), state.entries.map { it.conversationId })
    }

    @Test
    fun `clearRecoveryBackoff on unknown conversation is a no-op`() = runTest {
        offMain { layer.clearRecoveryBackoff("never-seen") }
        assertTrue(offMain { layer.getRecoveryState() }.entries.isEmpty())
    }

    @Test
    fun `setLastGlobalRejoinAttemptAt persists and overwrites the single global stamp`() = runTest {
        offMain { layer.setLastGlobalRejoinAttemptAt(111L) }
        assertEquals(
            111L,
            offMain { layer.getRecoveryState() }.lastGlobalRejoinAttemptAtMs,
        )

        offMain { layer.setLastGlobalRejoinAttemptAt(222L) }
        val state = offMain { layer.getRecoveryState() }
        assertEquals(222L, state.lastGlobalRejoinAttemptAtMs)
        // Still a single row / single stamp — entries are unaffected.
        assertTrue(state.entries.isEmpty())
    }

    @Test
    fun `markPendingLocalDelete is idempotent and round-trips group id`() = runTest {
        offMain {
            layer.markPendingLocalDelete("convo-1", "cafebabe")
            layer.markPendingLocalDelete("convo-1", "cafebabe") // idempotent re-mark
            layer.markPendingLocalDelete("convo-2", null)
        }

        val pending = offMain { layer.listPendingLocalDeletes() }
            .sortedBy { it.conversationId }
        assertEquals(2, pending.size)
        assertEquals(
            FfiPendingLocalDelete(conversationId = "convo-1", groupIdHex = "cafebabe"),
            pending[0],
        )
        assertEquals(
            FfiPendingLocalDelete(conversationId = "convo-2", groupIdHex = null),
            pending[1],
        )
    }

    @Test
    fun `clearPendingLocalDelete removes the completed intent`() = runTest {
        offMain {
            layer.markPendingLocalDelete("convo-1", "cafebabe")
            layer.markPendingLocalDelete("convo-2", null)
            layer.clearPendingLocalDelete("convo-1")
        }

        val pending = offMain { layer.listPendingLocalDeletes() }
        assertEquals(listOf("convo-2"), pending.map { it.conversationId })

        offMain { layer.clearPendingLocalDelete("convo-2") }
        assertTrue(offMain { layer.listPendingLocalDeletes() }.isEmpty())
    }
}
