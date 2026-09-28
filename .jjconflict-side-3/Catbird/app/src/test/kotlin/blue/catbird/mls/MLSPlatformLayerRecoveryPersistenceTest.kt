package blue.catbird.mls

import android.os.Build
import android.database.Cursor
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
import blue.catbird.data.local.db.entity.ConversationAliasEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.EpochKeyEntity
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.petrel.client.ATProtoClient
import io.mockk.mockk
import io.mockk.every
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private var diskDatabaseName: String? = null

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
        every { sessionManager.getSession() } returns session("did:plc:alice")
        layer = newLayer()
    }

    private fun newLayer(projections: NativeConversationProjectionStore = mockk(relaxed = true)) = MLSPlatformLayer(
        sessionManager = sessionManager,
        conversationDao = db.conversationDao(),
        messageDao = mockk<MessageDao>(relaxed = true),
        memberDao = mockk<MemberDao>(relaxed = true),
        membershipEventDao = mockk<MembershipEventDao>(relaxed = true),
        pendingMessageDao = db.pendingMessageDao(),
        ownCommitDao = mockk<OwnCommitDao>(relaxed = true),
        recoveryStateDao = recoveryStateDao,
        sequencerReceiptDao = db.sequencerReceiptDao(),
        atProtoClient = mockk<ATProtoClient>(relaxed = true),
        credentialStore = mockk<MLSCredentialStore>(relaxed = true),
        authorizedDeviceKeyResolver = mockk<AuthorizedDeviceKeyResolver>(relaxed = true),
        chatDeclarationResolver = mockk(relaxed = true),
        androidDeviceRecordPublisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true),
        profileRepository = mockk<ProfileRepository>(relaxed = true),
        groupMetadataResolver = mockk<MLSGroupMetadataResolver>(relaxed = true),
        mlsClientProvider = Provider { mockk<MLSClient>(relaxed = true) },
        requestReceiptResolver = mockk(relaxed = true),
        gatewaySessionStore = mockk(relaxed = true),
            nativeProjectionStore = projections,
    )

    @Test
    fun `malformed projection fails with typed storage error and leaves the account untouched`() = runTest {
        val provider = mockk<blue.catbird.di.DatabaseProvider> {
            every { getDatabase("did:plc:alice") } returns db
        }
        val platform = newLayer(NativeConversationProjectionStore(provider))
        val failure = runCatching { offMain { platform.commitConversationProjectionJson("{invalid-json") } }.exceptionOrNull()
        assertTrue(failure is OrchestratorBridgeException.Storage)
        assertTrue(db.conversationDao().getAllConversationsList("did:plc:alice").isEmpty())
        assertTrue(failure?.message?.contains("invalid-json") == false)
    }

    @After
    fun tearDown() {
        db.close()
        diskDatabaseName?.let { RuntimeEnvironment.getApplication().deleteDatabase(it) }
    }

    // Real Rust callbacks arrive on FFI background threads; the debug
    // main-thread guard (assertMlsCallbackNotMainThread) throws if we invoke
    // from the Robolectric main thread, so hop off it for every call.
    private suspend fun <T> offMain(block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private fun session(did: String) = SessionData(
        did = did,
        accessToken = "access",
        refreshToken = "refresh",
        gatewaySessionId = null,
        email = null,
        handle = null,
    )

    private suspend fun insertConversation(
        id: String = "convo-1",
        owner: String = "did:plc:alice",
        resetPending: Boolean = false,
        pendingGroup: String? = null,
        pendingGeneration: Int? = null,
        notifiedAtMs: Long? = null,
        quarantined: Boolean = false,
        quarantineReason: String? = null,
        quarantineSince: Long? = null,
        suspectedDids: String? = null,
    ) {
        db.conversationDao().insertConversation(
            ConversationEntity(
                conversationID = id,
                currentUserDID = owner,
                groupId = if (ConversationIdentity.isCanonicalStableID(id)) {
                    byteArrayOf(1, 2, 3)
                } else {
                    id.toByteArray()
                },
                epoch = 7,
                createdAt = Date(100L),
                updatedAt = Date(100L),
                resetPending = resetPending,
                resetPendingTargetGroupId = pendingGroup,
                resetPendingGeneration = pendingGeneration,
                pendingResetNotifiedAtMs = notifiedAtMs,
                isQuarantined = quarantined,
                quarantineReasonTag = quarantineReason,
                quarantineSinceMs = quarantineSince,
                quarantineSuspectedDids = suspectedDids,
            ),
        )
    }

    /** Every quarantine column, not just the flag — a stale reason or since
     *  would fail getConversationState's metadata-consistency validation. */
    private suspend fun assertQuarantineResidueCleared(id: String) {
        val row = db.conversationDao().getConversation(id)!!
        assertFalse("isQuarantined", row.isQuarantined)
        assertNull("quarantineReasonTag", row.quarantineReasonTag)
        assertNull("quarantineSinceMs", row.quarantineSinceMs)
        assertNull("quarantineSuspectedDids", row.quarantineSuspectedDids)
    }

    private suspend fun storageFailure(block: () -> Unit): OrchestratorBridgeException.Storage {
        val error = runCatching { offMain(block) }.exceptionOrNull()
        assertTrue("expected typed Storage, got $error", error is OrchestratorBridgeException.Storage)
        return error as OrchestratorBridgeException.Storage
    }

    @Test
    fun `reset outranks a later quarantine across restart and completes to active`() = runTest {
        // Ruling 2a: reset authority wins regardless of arrival order. The
        // reset write already cleared the suspected-DID list, so a later
        // quarantine only re-arms reason and since.
        insertConversation(
            id = STABLE_TEST_CONVERSATION,
            suspectedDids = "did:plc:mallory,did:plc:eve",
        )
        offMain {
            layer.markResetPending(STABLE_TEST_CONVERSATION, "aabbcc", 4, 123_456L)
            layer.markQuarantined(STABLE_TEST_CONVERSATION, "peer_bad_commit", 234_567L)
        }

        layer = newLayer()
        val state = offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!
        assertEquals("reset_pending", state.state)
        assertEquals("aabbcc", state.newGroupId)
        assertEquals(4, state.resetGeneration)
        assertEquals(123_456L, state.notifiedAtMs)
        // reset_pending never projects quarantine payload, even while the
        // underlying row still carries the later quarantine columns.
        assertNull(state.quarantineReason)
        assertNull(state.quarantinedSinceMs)
        assertNull(
            db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!.quarantineSuspectedDids,
        )

        // Completing the exact staged generation+target projects durable Active
        // and takes the residual quarantine columns with it.
        assertTrue(
            offMain {
                layer.completeResetPending(STABLE_TEST_CONVERSATION, 4, "aabbcc", 9uL)
            },
        )
        assertEquals(
            "active",
            offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!.state,
        )
        assertQuarantineResidueCleared(STABLE_TEST_CONVERSATION)
    }

    @Test
    fun `reset exits quarantine atomically and leaves no residue`() = runTest {
        insertConversation(suspectedDids = "did:plc:mallory")
        offMain {
            layer.markQuarantined("convo-1", "multi_peer_bad_commits", 55L)
            layer.markResetPending("convo-1", "ddeeff", 6, 66L)
        }
        // Assert before restart too: the clear is durable in the same write,
        // not a projection artifact recomputed on hydration.
        assertQuarantineResidueCleared("convo-1")

        layer = newLayer()
        val state = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", state.state)
        assertEquals("ddeeff", state.newGroupId)
        assertEquals(6, state.resetGeneration)
        assertEquals(66L, state.notifiedAtMs)
        assertQuarantineResidueCleared("convo-1")
    }

    @Test
    fun `quarantine without reset authority still projects quarantined`() = runTest {
        // Precedence flips only when reset authority is actually present; the
        // plain Layer 3 quarantine path is untouched by ruling 2a.
        insertConversation()
        offMain { layer.markQuarantined("convo-1", "peer_bad_commit", 4_242L) }

        layer = newLayer()
        val state = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("quarantined", state.state)
        assertEquals("peer_bad_commit", state.quarantineReason)
        assertEquals(4_242L, state.quarantinedSinceMs)
        assertNull(state.newGroupId)
    }

    @Test
    fun `legacy both-set crash-window row heals through adoption to active`() = runTest {
        // Simulates the artifact of the Rust runtime clearing quarantine in a
        // separate storage call after mark_reset_pending: a row persisted with
        // BOTH flags set, which no post-ruling write can produce.
        insertConversation(
            id = STABLE_TEST_CONVERSATION,
            resetPending = true,
            pendingGroup = "beefed",
            pendingGeneration = 11,
            notifiedAtMs = 111L,
            quarantined = true,
            quarantineReason = "peer_bad_commit",
            quarantineSince = 222L,
            suspectedDids = "did:plc:mallory",
        )

        layer = newLayer()
        val state = offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!
        assertEquals("reset_pending", state.state)
        assertEquals("beefed", state.newGroupId)
        assertEquals(11, state.resetGeneration)

        // Rust proceeds to adoption; the row must not re-project quarantined
        // once reset state is cleared.
        assertTrue(
            offMain {
                layer.completeResetPending(STABLE_TEST_CONVERSATION, 11, "beefed", 12uL)
            },
        )
        assertEquals(
            "active",
            offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!.state,
        )
        assertQuarantineResidueCleared(STABLE_TEST_CONVERSATION)
    }

    @Test
    fun `all payload-free conversation states survive restart with lowercase tags`() = runTest {
        listOf(
            "initializing" to "convo-initializing",
            "active" to "convo-active",
            "fork_detected" to "convo-fork",
            "needs_rejoin" to "convo-rejoin",
            "failed" to "convo-failed",
        ).forEach { (_, id) -> insertConversation(id = id) }

        offMain {
            layer.setConversationState("convo-initializing", "initializing")
            layer.setConversationState("convo-active", "active")
            layer.setConversationState("convo-fork", "fork_detected")
            layer.setConversationState("convo-rejoin", "needs_rejoin")
            layer.setConversationState("convo-failed", "failed")
        }

        layer = newLayer()
        listOf(
            "initializing" to "convo-initializing",
            "active" to "convo-active",
            "fork_detected" to "convo-fork",
            "needs_rejoin" to "convo-rejoin",
            "failed" to "convo-failed",
        ).forEach { (expected, id) ->
            assertEquals(expected, offMain { layer.getConversationState(id) }!!.state)
        }
    }

    @Test
    fun `the payload-free reset tag is a no-op and the quarantine tag fails closed`() = runTest {
        insertConversation(id = "convo-reset")
        insertConversation(id = "convo-quarantine")

        offMain {
            layer.setConversationState("convo-reset", "reset_pending")
            layer.setConversationState("convo-quarantine", "quarantined")
        }
        layer = newLayer()

        // Graft item 6: the reset tag carries none of the authority tuple, so
        // it no longer writes anything at all. Main persisted resetPending = 1
        // with a NULL payload — the partial ResetPending storage.rs:141
        // forbids — and its own read validation then bricked the row.
        val untouched = db.conversationDao().getConversation("convo-reset")!!
        assertFalse(untouched.resetPending)
        assertNull(untouched.resetPendingTargetGroupId)
        assertNull(untouched.resetPendingGeneration)
        assertNull(untouched.pendingResetNotifiedAtMs)
        assertNull(untouched.orchestratorState)
        assertNull(offMain { layer.getConversationState("convo-reset") })

        // The quarantine tag is unchanged: it still writes isQuarantined = 1
        // with NULL reason/since and so still fails its read validation until
        // `markQuarantined` supplies the metadata.
        storageFailure { layer.getConversationState("convo-quarantine") }
    }

    @Test
    fun `a coarse state tag cannot hydrate stale reset or quarantine metadata`() = runTest {
        insertConversation(id = "convo-reset")
        insertConversation(id = "convo-quarantine")
        offMain {
            layer.markResetPending("convo-reset", "abcd01", 1, 11L)
            layer.markQuarantined("convo-quarantine", "peer_bad_commit", 12L)
            layer.setConversationState("convo-reset", "reset_pending")
            layer.setConversationState("convo-quarantine", "quarantined")
        }

        // The reset tag left the committed tuple exactly as published.
        val reset = offMain { layer.getConversationState("convo-reset") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("abcd01", reset.newGroupId)
        assertEquals(1, reset.resetGeneration)
        // The quarantine tag blanked reason/since on an already-quarantined
        // row, so that one still fails closed until re-supplied.
        storageFailure { layer.getConversationState("convo-quarantine") }

        offMain {
            layer.markResetPending("convo-reset", "abcd02", 2, 21L)
            layer.markQuarantined("convo-quarantine", "multi_peer_bad_commits", 22L)
        }
        assertEquals("abcd02", offMain { layer.getConversationState("convo-reset") }!!.newGroupId)
        assertEquals(
            "multi_peer_bad_commits",
            offMain { layer.getConversationState("convo-quarantine") }!!.quarantineReason,
        )
    }

    @Test
    fun `unknown or noncanonical state tags fail closed without changing stored state`() = runTest {
        insertConversation()
        offMain { layer.setConversationState("convo-1", "active") }

        storageFailure { layer.setConversationState("convo-1", "Active") }
        storageFailure { layer.setConversationState("convo-1", "unknown") }

        assertEquals("active", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `state writes reject missing rows, reads report absence, cross tenant rows fail closed`() = runTest {
        insertConversation()

        storageFailure { layer.setConversationState("missing", "active") }
        // Sync reads state before projecting a conversation new to this device.
        assertNull(offMain { layer.getConversationState("missing") })

        every { sessionManager.getSession() } returns session("did:plc:bob")
        storageFailure { layer.setConversationState("convo-1", "failed") }
        storageFailure { layer.getConversationState("convo-1") }

        every { sessionManager.getSession() } returns session("did:plc:alice")
        assertNull(offMain { layer.getConversationState("convo-1") })
    }

    @Test
    fun `needs rejoin callbacks are tenant scoped durable and fail closed`() = runTest {
        insertConversation()

        offMain { layer.markNeedsRejoin("convo-1") }
        layer = newLayer()
        assertTrue(offMain { layer.needsRejoin("convo-1") })
        assertEquals("needs_rejoin", offMain { layer.getConversationState("convo-1") }!!.state)

        every { sessionManager.getSession() } returns session("did:plc:bob")
        storageFailure { layer.markNeedsRejoin("convo-1") }
        storageFailure { layer.needsRejoin("convo-1") }
        storageFailure { layer.clearRejoinFlag("convo-1") }
        storageFailure { layer.markNeedsRejoin("missing") }
        storageFailure { layer.needsRejoin("missing") }
        storageFailure { layer.clearRejoinFlag("missing") }

        every { sessionManager.getSession() } returns session("did:plc:alice")
        offMain { layer.clearRejoinFlag("convo-1") }
        layer = newLayer()
        assertFalse(offMain { layer.needsRejoin("convo-1") })
        assertEquals("active", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `set quarantined preserves reset payload and reset keeps outranking it`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "c0ffee", 9, 99L)
            layer.setConversationState("convo-1", "quarantined")
            layer.markQuarantined("convo-1", "peer_bad_commit", 100L)
        }

        layer = newLayer()
        val state = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", state.state)
        assertEquals("c0ffee", state.newGroupId)
        assertEquals(9, state.resetGeneration)
        assertEquals(99L, state.notifiedAtMs)

        // Clearing quarantine leaves the reset projection unchanged — the
        // payload was never destroyed by the overlay.
        offMain { layer.clearQuarantine("convo-1") }
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("c0ffee", reset.newGroupId)
        assertQuarantineResidueCleared("convo-1")
    }

    @Test
    fun `clearing rejoin flag preserves the reset projection`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "decafe", 10, 101L)
            layer.markQuarantined("convo-1", "repeated_framing_failures", 102L)
            layer.markNeedsRejoin("convo-1")
            layer.clearRejoinFlag("convo-1")
        }

        layer = newLayer()
        val state = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", state.state)
        assertEquals("decafe", state.newGroupId)
        // Graft item 1: `clearRejoinFlag` no longer retires the rejoin route
        // while a reset is committed. The reset IS the durable rejoin route
        // (storage.rs:202), and the recovery loop drives off `needsRejoin`, so
        // an unbound clear here used to strand the row: reset_pending forever,
        // never rejoined. Only `completeResetPending`'s exact generation+target
        // CAS clears it now.
        assertTrue(offMain { layer.needsRejoin("convo-1") })

        // Reset payload is independent of the rejoin flag and of the quarantine
        // overlay's lifecycle.
        offMain { layer.clearQuarantine("convo-1") }
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals(10, reset.resetGeneration)
        assertEquals(101L, reset.notifiedAtMs)
    }

    @Test
    fun `pending ids are tenant scoped and protected from generic expiry cleanup`() = runTest {
        insertConversation()
        offMain { layer.storePendingMessage("convo-1", "message-1") }
        db.pendingMessageDao().deleteOlderThan(Long.MAX_VALUE)

        every { sessionManager.getSession() } returns session("did:plc:bob")
        assertTrue(!offMain { layer.removePendingMessage("message-1") })
        every { sessionManager.getSession() } returns session("did:plc:alice")
        assertTrue(offMain { layer.removePendingMessage("message-1") })
        assertTrue(!offMain { layer.removePendingMessage("message-1") })
    }

    @Test
    fun `cross tenant reset quarantine pending and receipt mutations fail closed`() = runTest {
        insertConversation()
        every { sessionManager.getSession() } returns session("did:plc:bob")

        storageFailure { layer.getConversationState("convo-1") }
        storageFailure { layer.markResetPending("convo-1", "aa", 1, 2L) }
        storageFailure { layer.adoptResetPendingTarget("convo-1", 1, "aa", "bb") }
        storageFailure { layer.completeResetPending("convo-1", 1, "aa", 2uL) }
        storageFailure { layer.clearResetPendingForDelete("convo-1", 1) }
        storageFailure { layer.markQuarantined("convo-1", "peer_bad_commit", 3L) }
        storageFailure { layer.clearQuarantine("convo-1") }
        storageFailure { layer.storePendingMessage("convo-1", "message-1") }
        storageFailure {
            layer.storeSequencerReceipt(
                FfiSequencerReceipt(
                    convoId = "convo-1",
                    epoch = 7,
                    sequencerTerm = 0uL,
                    commitHash = byteArrayOf(1),
                    sequencerDid = "did:web:seq",
                    issuedAt = 9L,
                    signature = byteArrayOf(2),
                ),
            )
        }
        storageFailure { layer.getSequencerReceipts("convo-1", null) }
        storageFailure { layer.clearSequencerReceipts("convo-1") }

        every { sessionManager.getSession() } returns session("did:plc:alice")
        assertNull(offMain { layer.getConversationState("convo-1") })
        assertTrue(offMain { layer.getSequencerReceipts("convo-1", null) }.isEmpty())
    }

    @Test
    fun `malformed reset and quarantine state throw typed storage errors`() = runTest {
        insertConversation(resetPending = true, pendingGroup = "aa", pendingGeneration = 1)
        storageFailure { layer.getConversationState("convo-1") }

        db.conversationDao().updateConversation(
            db.conversationDao().getConversation("convo-1")!!.copy(
                resetPending = false,
                resetPendingTargetGroupId = null,
                resetPendingGeneration = null,
                pendingResetNotifiedAtMs = null,
                isQuarantined = true,
                quarantineReasonTag = "unknown_reason",
                quarantineSinceMs = 42L,
            ),
        )
        storageFailure { layer.getConversationState("convo-1") }
    }

    @Test
    fun `sequencer receipt bytes survive restart with tenant isolation`() = runTest {
        insertConversation()
        val receipt = FfiSequencerReceipt(
            convoId = "convo-1",
            epoch = 7,
            sequencerTerm = 0uL,
            commitHash = byteArrayOf(0, 0x80.toByte(), 0xff.toByte()),
            sequencerDid = "did:web:seq",
            issuedAt = Long.MIN_VALUE,
            signature = byteArrayOf(0xff.toByte(), 0, 0x7f),
        )
        offMain { layer.storeSequencerReceipt(receipt) }
        layer = newLayer()
        val loaded = offMain { layer.getSequencerReceipts("convo-1", 7) }.single()
        assertTrue(receipt.commitHash.contentEquals(loaded.commitHash))
        assertTrue(receipt.signature.contentEquals(loaded.signature))
    }

    @Test
    fun `sequencer receipt replay cannot replace authenticated signed content`() = runTest {
        insertConversation()
        val durable = FfiSequencerReceipt(
            convoId = "convo-1",
            epoch = 7,
            sequencerTerm = 1u,
            commitHash = byteArrayOf(1, 2, 3),
            sequencerDid = "did:web:seq",
            issuedAt = 100L,
            signature = byteArrayOf(4, 5, 6),
        )
        offMain { layer.storeSequencerReceipt(durable) }

        storageFailure {
            layer.storeSequencerReceipt(
                durable.copy(
                    sequencerDid = "did:web:attacker",
                    issuedAt = 200L,
                    signature = byteArrayOf(9, 9, 9),
                ),
            )
        }

        val loaded = offMain { layer.getSequencerReceipts("convo-1", 7) }.single()
        assertEquals(durable.sequencerDid, loaded.sequencerDid)
        assertEquals(durable.issuedAt, loaded.issuedAt)
        assertTrue(durable.signature.contentEquals(loaded.signature))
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
        insertConversation()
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
        insertConversation()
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
        insertConversation(id = "convo-1")
        insertConversation(id = "convo-2")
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
        offMain { layer.clearRecoveryBackoff(UNKNOWN_STABLE_CONVERSATION) }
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
        insertConversation(id = "convo-1")
        insertConversation(id = "convo-2")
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
        insertConversation(id = "convo-1")
        insertConversation(id = "convo-2")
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

    @Test
    fun `recovery state and pending delete intents are isolated by authenticated owner`() = runTest {
        insertConversation()
        offMain {
            layer.setRecoveryBackoff(
                FfiPersistedRecoveryBackoff("convo-1", 3u, 100L, 200L),
            )
            layer.setLastGlobalRejoinAttemptAt(300L)
            layer.markPendingLocalDelete("convo-1", "010203")
        }

        every { sessionManager.getSession() } returns session("did:plc:bob")
        val bobState = offMain { layer.getRecoveryState() }
        assertTrue(bobState.entries.isEmpty())
        assertNull(bobState.lastGlobalRejoinAttemptAtMs)
        assertTrue(offMain { layer.listPendingLocalDeletes() }.isEmpty())
        storageFailure { layer.clearRecoveryBackoff("convo-1") }
        storageFailure { layer.clearPendingLocalDelete("convo-1") }

        every { sessionManager.getSession() } returns session("did:plc:alice")
        assertEquals(1, offMain { layer.getRecoveryState() }.entries.size)
        assertEquals(300L, offMain { layer.getRecoveryState() }.lastGlobalRejoinAttemptAtMs)
        assertEquals(1, offMain { layer.listPendingLocalDeletes() }.size)
    }

    // ── Graft item 1: non-reset state writers cannot erase reset authority ──
    // Rust `engine.rs store_conversation_snapshot` writes `Active` on an
    // ordinary refresh with no reset guard, so every payload-free state write
    // reaching Room has to defend the committed tuple itself.

    @Test
    fun `active state callback cannot erase a committed reset tuple`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }

        // The exact shape of the live data-loss path on main: a plain refresh
        // projects Active straight through the tag-only callback.
        offMain { layer.setConversationState("convo-1", "active") }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertTrue("resetPending survives", row.resetPending)
        assertEquals("aabbcc", row.resetPendingTargetGroupId)
        assertEquals(4, row.resetPendingGeneration)
        assertEquals(123_456L, row.pendingResetNotifiedAtMs)
        assertEquals(4, row.resetGeneration)
        assertTrue("needsRejoin stays pinned by the reset route", row.needsRejoin)
        assertEquals("reset_pending", row.orchestratorState)

        val state = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", state.state)
        assertEquals("aabbcc", state.newGroupId)
        assertEquals(4, state.resetGeneration)
        assertEquals(123_456L, state.notifiedAtMs)
    }

    @Test
    fun `failed state callback cannot mark a reset-pending row unrecoverable`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }

        offMain { layer.setConversationState("convo-1", "failed") }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertFalse("unrecoverableLocal must not stick to a resettable row", row.unrecoverableLocal)
        assertTrue(row.resetPending)
        assertEquals("reset_pending", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `active state callback cannot erase quarantine authority`() = runTest {
        insertConversation()
        offMain { layer.markQuarantined("convo-1", "peer_bad_commit", 234_567L) }

        offMain { layer.setConversationState("convo-1", "active") }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertTrue("isQuarantined survives", row.isQuarantined)
        assertEquals("peer_bad_commit", row.quarantineReasonTag)
        assertEquals(234_567L, row.quarantineSinceMs)
        assertEquals("quarantined", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `state callback still projects normally on a clean row`() = runTest {
        insertConversation()

        offMain { layer.setConversationState("convo-1", "needs_rejoin") }
        var row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("needs_rejoin", row.orchestratorState)
        assertTrue(row.needsRejoin)

        offMain { layer.setConversationState("convo-1", "active") }
        row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("active", row.orchestratorState)
        assertFalse(row.needsRejoin)
        assertEquals(0, row.rejoinAttempts)
        assertNull(row.rejoinRequestedAt)
    }

    @Test
    fun `quarantine tag does not retire the rejoin route a reset published`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "aabbcc", 4, 123_456L)
            layer.setConversationState("convo-1", "quarantined")
        }

        // Row-level assertions only: the payload-free `quarantined` tag writes
        // isQuarantined = 1 with NULL reason/since, which getConversationState
        // rejects as incomplete quarantine metadata regardless of precedence.
        // That validation is pre-existing main behaviour and out of scope here.
        val row = db.conversationDao().getConversation("convo-1")!!
        assertTrue("needsRejoin survives the quarantine tag", row.needsRejoin)
        assertTrue(row.resetPending)
        assertEquals("aabbcc", row.resetPendingTargetGroupId)
        assertEquals(4, row.resetPendingGeneration)
    }

    @Test
    fun `clearRejoinFlag cannot retire the rejoin route a reset published`() = runTest {
        insertConversation(id = STABLE_TEST_CONVERSATION)
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, "aabbcc", 4, 123_456L) }

        offMain { layer.clearRejoinFlag(STABLE_TEST_CONVERSATION) }

        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        assertTrue("only completeResetPending may clear rejoin here", row.needsRejoin)
        assertTrue(row.resetPending)

        // …and the exact-CAS completion still does.
        assertTrue(
            offMain {
                layer.completeResetPending(STABLE_TEST_CONVERSATION, 4, "aabbcc", 9uL)
            },
        )
        val done = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        assertFalse(done.needsRejoin)
        assertFalse(done.resetPending)
    }

    @Test
    fun `payload-free clear callback fails closed and preserves reset authority`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }

        storageFailure { layer.clearResetPending("convo-1") }

        val reloaded = db.conversationDao().getConversation("convo-1")!!
        assertTrue(reloaded.resetPending)
        assertEquals("aabbcc", reloaded.resetPendingTargetGroupId)
        assertEquals(4, reloaded.resetPendingGeneration)
        assertEquals(123_456L, reloaded.pendingResetNotifiedAtMs)
        assertEquals("reset_pending", reloaded.orchestratorState)
        assertTrue(reloaded.needsRejoin)
    }

    // ── Graft item 3: monotonic reset authority ────────────────────────────
    // storage.rs:206 — the commit must reject stale generations. Main had no
    // generation predicate at all: a late-delivered older generation
    // overwrote a newer committed reset AND lowered resetGeneration.
    // Three WHERE shapes are legal; every other row state matches nothing.

    @Test
    fun `shape 1 - a clean row accepts a reset above its high-water mark`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertTrue(row.resetPending)
        assertEquals("aabbcc", row.resetPendingTargetGroupId)
        assertEquals(4, row.resetPendingGeneration)
        assertEquals(123_456L, row.pendingResetNotifiedAtMs)
        assertEquals(4, row.resetGeneration)
        assertTrue("reset publishes the durable rejoin route", row.needsRejoin)
        assertFalse(row.unrecoverableLocal)
    }

    @Test
    fun `shape 2 - a committed reset is superseded only by a strictly newer generation`() =
        runTest {
            insertConversation()
            offMain { layer.markResetPending("convo-1", "aabbcc", 4, 100L) }
            offMain { layer.markResetPending("convo-1", "ddeeff", 7, 200L) }

            val row = db.conversationDao().getConversation("convo-1")!!
            assertEquals("ddeeff", row.resetPendingTargetGroupId)
            assertEquals(7, row.resetPendingGeneration)
            assertEquals(200L, row.pendingResetNotifiedAtMs)
            assertEquals(7, row.resetGeneration)
        }

    @Test
    fun `shape 3 - an exact replay is idempotent and does not disturb the row`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }
        val first = db.conversationDao().getConversation("convo-1")!!

        // Both the global (AppState) and per-convo WS subscriptions deliver
        // the same reset, so duplicate calls are the routine case.
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 123_456L) }

        val second = db.conversationDao().getConversation("convo-1")!!
        assertEquals(first.resetPendingTargetGroupId, second.resetPendingTargetGroupId)
        assertEquals(first.resetPendingGeneration, second.resetPendingGeneration)
        assertEquals(first.pendingResetNotifiedAtMs, second.pendingResetNotifiedAtMs)
        assertEquals(first.resetGeneration, second.resetGeneration)
        assertEquals("reset_pending", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `a stale generation is a logged no-op, not an ownership failure`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "ddeeff", 7, 200L) }

        // Late delivery of an older generation. Main overwrote the newer
        // committed reset with it and lowered resetGeneration.
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 100L) }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("ddeeff", row.resetPendingTargetGroupId)
        assertEquals(7, row.resetPendingGeneration)
        assertEquals(200L, row.pendingResetNotifiedAtMs)
        assertEquals(7, row.resetGeneration)
    }

    @Test
    fun `a stale generation below an already-adopted high-water mark is a no-op`() = runTest {
        insertConversation(id = STABLE_TEST_CONVERSATION)
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, "aabbcc", 4, 100L) }
        assertTrue(
            offMain {
                layer.completeResetPending(STABLE_TEST_CONVERSATION, 4, "aabbcc", 9uL)
            },
        )

        // The row is clean again but carries the high-water mark. Replaying
        // the generation we already adopted must not re-arm reset authority.
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, "aabbcc", 4, 100L) }

        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        assertFalse("adopted generation must not re-arm reset", row.resetPending)
        assertNull(row.resetPendingTargetGroupId)
        assertNull(row.resetPendingGeneration)
        assertEquals(4, row.resetGeneration)
        assertEquals(
            "active",
            offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!.state,
        )
    }

    @Test
    fun `an equal-generation conflicting target fails closed`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 100L) }

        // Same generation, different target: this is a real disagreement about
        // who won the reset race, not a replay. It must not be swallowed.
        val error = storageFailure { layer.markResetPending("convo-1", "ddeeff", 4, 100L) }
        assertTrue(
            "unexpected message: ${error.message}",
            error.message.orEmpty().contains("Conflicting reset payload for committed generation"),
        )

        // …and an equal generation with a different notification instant is
        // the same class of disagreement.
        storageFailure { layer.markResetPending("convo-1", "aabbcc", 4, 999L) }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("aabbcc", row.resetPendingTargetGroupId)
        assertEquals(100L, row.pendingResetNotifiedAtMs)
    }

    @Test
    fun `clearRejoinFlag still clears rejoin on a non-reset row`() = runTest {
        insertConversation()
        offMain { layer.markNeedsRejoin("convo-1") }
        assertTrue(db.conversationDao().getConversation("convo-1")!!.needsRejoin)

        offMain { layer.clearRejoinFlag("convo-1") }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertFalse(row.needsRejoin)
        assertNull(row.rejoinRequestedAt)
        assertEquals(0, row.rejoinAttempts)
    }

    // ── Graft item 7: payload validation + per-conversation commit lock ─────

    @Test
    fun `a non-canonical group id is refused on the way in`() = runTest {
        insertConversation()

        // Uppercase hex is not the canonical FFI representation. Accepting it
        // would let two spellings of the same group id fail to match each
        // other in `resetPendingTargetGroupId = :expected`, silently turning an
        // idempotent replay into a "conflicting target".
        storageFailure { layer.markResetPending("convo-1", "AABBCC", 4, 100L) }
        // Odd length is not hex at all.
        storageFailure { layer.markResetPending("convo-1", "aabbc", 4, 100L) }
        // Empty is not a target.
        storageFailure { layer.markResetPending("convo-1", "", 4, 100L) }
        // Non-hex characters.
        storageFailure { layer.markResetPending("convo-1", "zzzz", 4, 100L) }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertFalse("nothing may be committed from an invalid payload", row.resetPending)
        assertNull(row.resetPendingTargetGroupId)
    }

    @Test
    fun `negative generations and timestamps are refused`() = runTest {
        insertConversation()

        storageFailure { layer.markResetPending("convo-1", "aabbcc", -1, 100L) }
        storageFailure { layer.markResetPending("convo-1", "aabbcc", 4, -1L) }
        storageFailure { layer.clearResetPendingForDelete("convo-1", -1) }

        assertFalse(db.conversationDao().getConversation("convo-1")!!.resetPending)
    }

    @Test
    fun `the other reset callbacks validate their targets too`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabbcc", 4, 100L) }

        storageFailure { layer.adoptResetPendingTarget("convo-1", 4, "AABBCC", "ddeeff") }
        storageFailure { layer.adoptResetPendingTarget("convo-1", 4, "aabbcc", "DDEEFF") }
        storageFailure { layer.completeResetPending("convo-1", 4, "AABBCC", 9uL) }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("aabbcc", row.resetPendingTargetGroupId)
        assertTrue(row.resetPending)
    }

    @Test
    fun `stored reset residue on a row with no reset committed fails closed`() = runTest {
        // resetPending = 0 but the payload columns are populated: no writer can
        // produce this, so it is corruption rather than a legacy shape.
        insertConversation(
            resetPending = false,
            pendingGroup = "aabbcc",
            pendingGeneration = 4,
            notifiedAtMs = 100L,
        )
        storageFailure { layer.getConversationState("convo-1") }
    }

    @Test
    fun `a committed reset with a partial payload fails closed`() = runTest {
        insertConversation(
            resetPending = true,
            pendingGroup = "aabbcc",
            pendingGeneration = 4,
            notifiedAtMs = null,
        )
        val error = storageFailure { layer.getConversationState("convo-1") }
        assertTrue(
            "unexpected message: ${error.message}",
            error.message.orEmpty().contains("missing mandatory persisted metadata"),
        )
    }

    @Test
    fun `a committed reset with a non-canonical stored target fails closed`() = runTest {
        insertConversation(
            resetPending = true,
            pendingGroup = "AABBCC",
            pendingGeneration = 4,
            notifiedAtMs = 100L,
        )
        storageFailure { layer.getConversationState("convo-1") }
    }

    @Test
    fun `a legacy reset row is healed forward rather than refused`() = runTest {
        // Ruling 2a: a row committed before items 1/3 landed has no state tag,
        // no durable rejoin route, and a high-water mark that disagrees with
        // its own generation. It violates every post-fix invariant and must
        // still be actionable — refusing it would brick the rows the ruling
        // exists to rescue.
        insertConversation(
            id = STABLE_TEST_CONVERSATION,
            resetPending = true,
            pendingGroup = "beefed",
            pendingGeneration = 11,
            notifiedAtMs = 111L,
        )

        val state = offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!
        assertEquals("reset_pending", state.state)
        assertEquals("beefed", state.newGroupId)
        assertEquals(11, state.resetGeneration)

        assertTrue(
            offMain {
                layer.completeResetPending(STABLE_TEST_CONVERSATION, 11, "beefed", 12uL)
            },
        )
        assertEquals(
            "active",
            offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!.state,
        )
    }

    @Test
    fun `concurrent reset commits on one conversation stay monotonic`() = runTest {
        insertConversation()

        // Without the per-(tenant, conversation) lock these interleave: both
        // read "no reset committed", both match WHERE shape 1, and the winner
        // is whichever writes last in wall-clock order rather than whichever
        // carries the higher generation.
        withContext(Dispatchers.Default) {
            val jobs = (1..8).map { gen ->
                async {
                    runCatching {
                        layer.markResetPending("convo-1", "%02x".format(gen).repeat(3), gen, gen * 10L)
                    }
                }
            }
            jobs.awaitAll()
        }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("the highest generation must win", 8, row.resetPendingGeneration)
        assertEquals(8, row.resetGeneration)
        assertEquals("080808", row.resetPendingTargetGroupId)
        assertEquals(80L, row.pendingResetNotifiedAtMs)
        assertEquals("reset_pending", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `the commit lock is per conversation, not global`() = runTest {
        insertConversation(id = "convo-a")
        insertConversation(id = "convo-b")

        offMain {
            layer.markResetPending("convo-a", "aabbcc", 4, 100L)
            layer.markResetPending("convo-b", "ddeeff", 9, 200L)
        }

        assertEquals(4, db.conversationDao().getConversation("convo-a")!!.resetPendingGeneration)
        assertEquals(9, db.conversationDao().getConversation("convo-b")!!.resetPendingGeneration)
    }

    private suspend fun insertExitConversation() {
        insertConversation(id = STABLE_TEST_CONVERSATION)
        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        db.conversationDao().updateConversation(row.copy(groupId = ByteArray(32) { 1 }))
    }

    /** Full persisted rows, including blobs; entity equality omits recovery fields. */
    private fun storedRows(table: String): List<List<String?>> =
        db.openHelper.readableDatabase.query("SELECT * FROM $table ORDER BY rowid").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add((0 until cursor.columnCount).map { column ->
                        when (cursor.getType(column)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(column).joinToString("") { "%02x".format(it) }
                            else -> cursor.getString(column)
                        }
                    })
                }
            }
        }

    @Test
    fun `accepted exit retires exact reset and survives database reopen with history keys and aliases`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        diskDatabaseName = "account-exit-${java.util.UUID.randomUUID()}.db"
        db.close()
        db = Room.databaseBuilder(context, MLSDatabase::class.java, diskDatabaseName!!)
            .allowMainThreadQueries().build()
        recoveryStateDao = db.recoveryStateDao()
        layer = newLayer()
        insertExitConversation()
        val before = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        db.conversationDao().updateConversation(before.copy(joinEpoch = 3, lastSyncedSeq = 71))
        db.messageDao().insertMessage(MessageEntity(
            messageID = "history-before-exit", currentUserDID = "did:plc:alice",
            conversationID = STABLE_TEST_CONVERSATION, senderDID = "did:plc:bob",
            sentAt = Date(12), epoch = 3, sequenceNumber = 71,
            ciphertext = byteArrayOf(7, 6, 5), payloadEncrypted = byteArrayOf(4, 3, 2),
            entryHmac = byteArrayOf(1, 8, 9), payloadKeyVersion = 1,
            cryptoBindingConversationID = "old-storage-binding",
        ))
        db.epochKeyDao().insertEpochKey(EpochKeyEntity(
            epochKeyID = "test-key", conversationID = STABLE_TEST_CONVERSATION,
            currentUserDID = "did:plc:alice", epoch = 3,
            keyMaterial = byteArrayOf(11, 12, 13), createdAt = Date(13),
        ))
        db.conversationAliasDao().insert(ConversationAliasEntity(
            ownerUserDID = "did:plc:alice", aliasKind = "raw", aliasID = "old-storage-binding",
            canonicalConversationID = STABLE_TEST_CONVERSATION, groupId = ByteArray(32) { 1 },
            incarnationEpoch = 3, resetGeneration = 0,
        ))
        val history = storedRows("messages")
        val keys = storedRows("epoch_keys")
        val oldAlias = db.conversationAliasDao().findByAliasID("did:plc:alice", "old-storage-binding")
        offMain {
            layer.markResetPending(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 100L)
            layer.markQuarantined(STABLE_TEST_CONVERSATION, "peer_bad_commit", 200L)
        }
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 9uL, "closed") })
        db.close()
        db = Room.databaseBuilder(context, MLSDatabase::class.java, diskDatabaseName!!)
            .allowMainThreadQueries().build()
        recoveryStateDao = db.recoveryStateDao()
        layer = newLayer()
        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        assertEquals("closed", offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!.state)
        assertArrayEquals(ByteArray(32) { 0xaa.toByte() }, row.groupId)
        assertEquals(9L, row.epoch)
        assertEquals("exit does not invent a join epoch", 3L, row.joinEpoch)
        assertEquals(71L, row.lastSyncedSeq)
        assertEquals(4, row.resetGeneration)
        assertFalse(row.resetPending)
        assertFalse(row.needsRejoin)
        assertFalse(row.isActive)
        assertNull(row.resetPendingTargetGroupId)
        assertNull(row.resetPendingGeneration)
        assertNull(row.pendingResetNotifiedAtMs)
        assertQuarantineResidueCleared(STABLE_TEST_CONVERSATION)
        assertEquals(history, storedRows("messages"))
        assertEquals(keys, storedRows("epoch_keys"))
        assertEquals(oldAlias, db.conversationAliasDao().findByAliasID("did:plc:alice", "old-storage-binding"))
        val predecessor = db.conversationAliasDao().findByAliasID("did:plc:alice", EXIT_PREDECESSOR).single()
        assertEquals("historical", predecessor.aliasKind)
        assertEquals(4, predecessor.resetGeneration)
        assertEquals(7L, predecessor.incarnationEpoch)
        val completed = storedRows("conversations")
        val aliases = storedRows("conversation_aliases")
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 9uL, "closed") })
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, null, 9uL, "closed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 3, 9uL, "closed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 10uL, "closed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 9uL, "device_removed") })
        offMain {
            layer.setConversationState(STABLE_TEST_CONVERSATION, "active")
            layer.setConversationState(STABLE_TEST_CONVERSATION, "needs_rejoin")
            layer.setConversationState(STABLE_TEST_CONVERSATION, "failed")
        }
        assertEquals(completed, storedRows("conversations"))
        assertEquals(aliases, storedRows("conversation_aliases"))
    }

    @Test
    fun `account exit rejects stale generation different target unbound reset and wrong owner without writes`() = runTest {
        insertExitConversation()
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, EXIT_TARGET, 8, 100L) }
        val before = storedRows("conversations")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 7, 9uL, "closed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_OTHER, 8, 9uL, "closed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 9uL, "closed") })
        every { sessionManager.getSession() } returns session("did:plc:bob")
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 8, 9uL, "closed") }
        assertEquals(before, storedRows("conversations"))
        assertTrue(storedRows("conversation_aliases").isEmpty())
    }

    @Test
    fun `account exit rejects malformed projections and partial reset without writes`() = runTest {
        insertExitConversation()
        insertConversation(id = "convo-legacy")
        val legacy = db.conversationDao().getConversation("convo-legacy")!!
        db.conversationDao().updateConversation(legacy.copy(groupId = ByteArray(32) { 2 }))
        val before = storedRows("conversations")
        for (state in listOf("active", "reset_pending", "Closed", "unknown")) {
            storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 9uL, state) }
        }
        storageFailure { layer.completeAccountExit("convo-legacy", "02".repeat(32), null, 9uL, "closed") }
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, "aabbcc", null, 9uL, "closed") }
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET.uppercase(), null, 9uL, "closed") }
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 0, 9uL, "closed") }
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, -1, 9uL, "closed") }
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 9_007_199_254_740_992uL, "closed") }
        assertEquals(before, storedRows("conversations"))
        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        db.conversationDao().updateConversation(row.copy(resetPending = true, resetPendingGeneration = 4))
        val partial = storedRows("conversations")
        storageFailure { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 9uL, "closed") }
        assertEquals(partial, storedRows("conversations"))
    }

    @Test
    fun `non-reset exit binds exact group and preserves completed reset high-water`() = runTest {
        insertExitConversation()
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 100L) }
        assertTrue(offMain { layer.completeResetPending(STABLE_TEST_CONVERSATION, 4, EXIT_TARGET, 9uL) })
        val before = storedRows("conversations")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 10uL, "device_removed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 10uL, "device_removed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, null, 8uL, "device_removed") })
        assertEquals(before, storedRows("conversations"))
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, null, 10uL, "device_removed") })
        layer = newLayer()
        assertEquals("device_removed", offMain { layer.getConversationState(STABLE_TEST_CONVERSATION) }!!.state)
        assertEquals(4, db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!.resetGeneration)
        val terminal = storedRows("conversations")
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 10uL, "device_removed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 11uL, "device_removed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 10uL, "closed") })
        offMain { layer.setConversationState(STABLE_TEST_CONVERSATION, "active") }
        assertEquals(terminal, storedRows("conversations"))
    }

    @Test
    fun `account exit cannot consume a newer fence or conflicting predecessor alias`() = runTest {
        insertExitConversation()
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 100L) }
        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        db.conversationDao().updateConversation(row.copy(resetGeneration = 5))
        val newer = storedRows("conversations")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 9uL, "closed") })
        assertEquals(newer, storedRows("conversations"))
        db.conversationDao().updateConversation(row)
        db.conversationAliasDao().insert(ConversationAliasEntity(
            ownerUserDID = "did:plc:alice", aliasKind = "historical", aliasID = EXIT_PREDECESSOR,
            canonicalConversationID = STABLE_TEST_CONVERSATION, groupId = ByteArray(32) { 1 },
            incarnationEpoch = 7, resetGeneration = 1,
        ))
        val before = storedRows("conversations")
        val aliases = storedRows("conversation_aliases")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 9uL, "closed") })
        assertEquals(before, storedRows("conversations"))
        assertEquals(aliases, storedRows("conversation_aliases"))
    }

    @Test
    fun `account exit rejects same-group epoch rollback but permits a new reset group epoch restart`() = runTest {
        insertExitConversation()
        offMain { layer.markResetPending(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, 4, 100L) }
        val before = storedRows("conversations")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, 4, 6uL, "closed") })
        assertEquals(before, storedRows("conversations"))
        assertTrue(offMain { layer.adoptResetPendingTarget(STABLE_TEST_CONVERSATION, 4, EXIT_PREDECESSOR, EXIT_TARGET) })
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 1uL, "closed") })
        assertEquals(1L, db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!.epoch)
    }

    @Test
    fun `fresh accepted exits advance device removal while closed remains permanent`() = runTest {
        insertExitConversation()
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 8uL, "device_removed") })
        val removed = storedRows("conversations")
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 8uL, "device_removed") })
        assertEquals(removed, storedRows("conversations"))
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 7uL, "closed") })
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 9uL, "device_removed") })
        assertEquals(9L, db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!.epoch)
        assertTrue(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 10uL, "closed") })
        val closed = storedRows("conversations")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 11uL, "device_removed") })
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_PREDECESSOR, null, 11uL, "closed") })
        assertEquals(closed, storedRows("conversations"))
        // Even a legacy pending-reset overlay cannot turn Closed into a successor.
        val row = db.conversationDao().getConversation(STABLE_TEST_CONVERSATION)!!
        db.conversationDao().updateConversation(row.copy(resetPending = true,
            resetPendingTargetGroupId = EXIT_TARGET, resetPendingGeneration = 4,
            pendingResetNotifiedAtMs = 100L, resetGeneration = 4, needsRejoin = true))
        val maskedClosed = storedRows("conversations")
        assertFalse(offMain { layer.completeAccountExit(STABLE_TEST_CONVERSATION, EXIT_TARGET, 4, 1uL, "device_removed") })
        assertEquals(maskedClosed, storedRows("conversations"))
    }

    private companion object {
        val EXIT_PREDECESSOR = "01".repeat(32)
        val EXIT_TARGET = "aa".repeat(32)
        val EXIT_OTHER = "bb".repeat(32)
        const val STABLE_TEST_CONVERSATION = "11111111-1111-4111-8111-111111111111"
        const val UNKNOWN_STABLE_CONVERSATION = "99999999-9999-4999-8999-999999999999"
    }
}
