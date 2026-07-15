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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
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

    private fun newLayer() = MLSPlatformLayer(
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
        androidDeviceRecordPublisher = mockk<AndroidDeviceRecordPublisher>(relaxed = true),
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
        currentEpoch: Long = 7L,
        joinEpoch: Long = 7L,
    ) {
        db.conversationDao().insertConversation(
            ConversationEntity(
                conversationID = id,
                currentUserDID = owner,
                groupId = id.toByteArray(),
                epoch = currentEpoch,
                joinEpoch = joinEpoch,
                createdAt = Date(100L),
                updatedAt = Date(100L),
                resetPending = resetPending,
                pendingNewGroupId = pendingGroup,
                pendingResetGeneration = pendingGeneration,
                pendingResetNotifiedAtMs = notifiedAtMs,
                isQuarantined = quarantined,
                quarantineReasonTag = quarantineReason,
                quarantineSinceMs = quarantineSince,
                quarantineSuspectedDids = suspectedDids,
            ),
        )
    }

    @Test
    fun `landed epoch completion atomically replaces divergent current and join epochs`() = runTest {
        insertConversation(currentEpoch = 741L, joinEpoch = 742L)
        offMain { layer.markResetPending("convo-1", "aabb", 9, 900L) }

        assertTrue(offMain { layer.completeResetPending("convo-1", 9, "aabb", 3uL) })

        val completed = db.conversationDao().getConversation("convo-1")!!
        assertArrayEquals(byteArrayOf(0xaa.toByte(), 0xbb.toByte()), completed.groupId)
        assertEquals(3L, completed.epoch)
        assertEquals(3L, completed.joinEpoch)
        assertEquals("active", completed.orchestratorState)
        assertFalse(completed.resetPending)
        assertFalse(completed.needsRejoin)
    }

    private suspend fun storageFailure(block: () -> Unit): OrchestratorBridgeException.Storage {
        val error = runCatching { offMain(block) }.exceptionOrNull()
        assertTrue("expected typed Storage, got $error", error is OrchestratorBridgeException.Storage)
        return error as OrchestratorBridgeException.Storage
    }

    @Test
    fun `restart hydrates lowercase quarantine before exact reset completion`() = runTest {
        insertConversation(suspectedDids = "did:plc:mallory,did:plc:eve")
        offMain {
            layer.markResetPending("convo-1", "aabbcc", 4, 123_456L)
            layer.markQuarantined("convo-1", "peer_bad_commit", 234_567L)
        }

        layer = newLayer()
        val quarantined = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("quarantined", quarantined.state)
        assertEquals("aabbcc", quarantined.newGroupId)
        assertEquals(4, quarantined.resetGeneration)
        assertEquals(123_456L, quarantined.notifiedAtMs)
        assertEquals("peer_bad_commit", quarantined.quarantineReason)
        assertEquals(234_567L, quarantined.quarantinedSinceMs)
        assertEquals(
            "did:plc:mallory,did:plc:eve",
            db.conversationDao().getConversation("convo-1")!!.quarantineSuspectedDids,
        )

        offMain { layer.clearQuarantine("convo-1") }
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("aabbcc", reset.newGroupId)
        assertEquals(4, reset.resetGeneration)
        assertEquals(123_456L, reset.notifiedAtMs)

        assertTrue(offMain { layer.needsRejoin("convo-1") })
        assertArrayEquals(
            "convo-1".toByteArray(),
            db.conversationDao().getConversation("convo-1")!!.groupId,
        )
        assertTrue(offMain { layer.completeResetPending("convo-1", 4, "aabbcc", 8uL) })
        assertEquals("active", offMain { layer.getConversationState("convo-1") }!!.state)
        assertFalse(offMain { layer.needsRejoin("convo-1") })
        assertArrayEquals(
            byteArrayOf(0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte()),
            db.conversationDao().getConversation("convo-1")!!.groupId,
        )
    }

    @Test
    fun `authoritative winner adoption survives restart without moving current mapping`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "aabb", 9, 123_456L)
            layer.markQuarantined("convo-1", "peer_bad_commit", 234_567L)
        }
        val predecessorGroup = db.conversationDao().getConversation("convo-1")!!.groupId

        assertTrue(
            offMain {
                layer.adoptResetPendingTarget(
                    conversationId = "convo-1",
                    expectedGeneration = 9,
                    expectedOldTarget = "aabb",
                    authoritativeNewTarget = "ccdd",
                )
            },
        )

        layer = newLayer()
        val row = db.conversationDao().getConversation("convo-1")!!
        assertEquals("ccdd", row.pendingNewGroupId)
        assertEquals(9, row.pendingResetGeneration)
        assertEquals(123_456L, row.pendingResetNotifiedAtMs)
        assertEquals(9, row.lastKnownResetGeneration)
        assertTrue(row.resetPending)
        assertTrue(row.needsRejoin)
        assertTrue(row.isQuarantined)
        assertEquals("quarantined", row.orchestratorState)
        assertArrayEquals(predecessorGroup, row.groupId)
    }

    @Test
    fun `authoritative winner adoption rejects stale generation and old target`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabb", 9, 123_456L) }

        assertFalse(
            offMain {
                layer.adoptResetPendingTarget("convo-1", 8, "aabb", "ccdd")
            },
        )
        assertFalse(
            offMain {
                layer.adoptResetPendingTarget("convo-1", 9, "eeff", "ccdd")
            },
        )
        assertEquals("aabb", db.conversationDao().getConversation("convo-1")!!.pendingNewGroupId)
    }

    @Test
    fun `two platform layers serialize competing winner adoption`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabb", 9, 123_456L) }
        val secondLayer = newLayer()
        val candidates = listOf("ccdd", "eeff")
        val layers = listOf(layer, secondLayer)

        val results = layers.zip(candidates).map { (candidateLayer, candidate) ->
            async(Dispatchers.Default) {
                candidateLayer.adoptResetPendingTarget(
                    "convo-1", 9, "aabb", candidate,
                )
            }
        }.awaitAll()

        assertEquals(1, results.count { it })
        assertEquals(1, results.count { !it })
        val winner = candidates[results.indexOf(true)]
        assertEquals(winner, db.conversationDao().getConversation("convo-1")!!.pendingNewGroupId)
    }

    @Test
    fun `quarantine then reset retains both states in the same order after restart`() = runTest {
        insertConversation()
        offMain {
            layer.markQuarantined("convo-1", "multi_peer_bad_commits", 55L)
            layer.markResetPending("convo-1", "ddeeff", 6, 66L)
        }
        layer = newLayer()
        val state = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("quarantined", state.state)
        assertEquals("ddeeff", state.newGroupId)
        assertEquals(6, state.resetGeneration)
        assertEquals(66L, state.notifiedAtMs)
    }

    @Test
    fun `exact completion is rejected while quarantine overlays the reset`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "ddeeff", 6, 66L)
            layer.markQuarantined("convo-1", "multi_peer_bad_commits", 55L)
        }

        assertFalse(offMain { layer.completeResetPending("convo-1", 6, "ddeeff", 8uL) })
        layer = newLayer()
        val row = db.conversationDao().getConversation("convo-1")!!
        assertTrue(row.resetPending)
        assertTrue(row.isQuarantined)
        assertEquals("quarantined", row.orchestratorState)
        assertEquals("quarantined", offMain { layer.getConversationState("convo-1") }!!.state)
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
    fun `reset tag remains uncommitted while quarantine tag fails closed`() = runTest {
        insertConversation(id = "convo-reset")
        insertConversation(id = "convo-quarantine")

        offMain { layer.setConversationState("convo-reset", "fork_detected") }

        offMain {
            layer.setConversationState("convo-reset", "reset_pending")
            layer.setConversationState("convo-quarantine", "quarantined")
        }
        layer = newLayer()

        assertEquals(
            "fork_detected",
            offMain { layer.getConversationState("convo-reset") }!!.state,
        )
        storageFailure { layer.getConversationState("convo-quarantine") }
    }

    @Test
    fun `coarse reset tag cannot replace committed payload`() = runTest {
        insertConversation(id = "convo-reset")
        offMain {
            layer.markResetPending("convo-reset", "aabbcc", 1, 11L)
            layer.setConversationState("convo-reset", "reset_pending")
        }

        layer = newLayer()
        val reset = offMain { layer.getConversationState("convo-reset") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("aabbcc", reset.newGroupId)
        assertEquals(1, reset.resetGeneration)
        assertEquals(11L, reset.notifiedAtMs)
    }

    @Test
    fun `tag-only reset callback preserves prior state across restart`() = runTest {
        insertConversation()
        offMain {
            layer.setConversationState("convo-1", "fork_detected")
            layer.setConversationState("convo-1", "reset_pending")
        }

        layer = newLayer()
        assertEquals(
            "fork_detected",
            offMain { layer.getConversationState("convo-1") }!!.state,
        )
    }

    @Test
    fun `malformed reset callback payload is rejected without changing prior state`() = runTest {
        insertConversation()
        offMain { layer.setConversationState("convo-1", "fork_detected") }

        listOf(
            Triple("", 1, 1L),
            Triple("abc", 1, 1L),
            Triple("not-hex", 1, 1L),
            Triple("aabb", -1, 1L),
            Triple("aabb", 1, -1L),
        ).forEach { (newGroupId, generation, notifiedAtMs) ->
            storageFailure {
                layer.markResetPending(
                    "convo-1",
                    newGroupId,
                    generation,
                    notifiedAtMs,
                )
            }
        }

        layer = newLayer()
        assertEquals(
            "fork_detected",
            offMain { layer.getConversationState("convo-1") }!!.state,
        )
        val row = db.conversationDao().getConversation("convo-1")!!
        assertFalse(row.resetPending)
        assertNull(row.pendingNewGroupId)
        assertNull(row.pendingResetGeneration)
        assertNull(row.pendingResetNotifiedAtMs)
    }

    @Test
    fun `stale reset callback cannot replace newer committed generation after restart`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "2222", 2, 200L)
            layer.markResetPending("convo-1", "1111", 1, 100L)
        }

        layer = newLayer()
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("2222", reset.newGroupId)
        assertEquals(2, reset.resetGeneration)
        assertEquals(200L, reset.notifiedAtMs)
    }

    @Test
    fun `concurrent reset callbacks commit the highest generation across layer instances`() = runTest {
        val secondLayer = newLayer()
        repeat(20) { index ->
            val conversationId = "convo-race-$index"
            insertConversation(id = conversationId)
            listOf(
                async(Dispatchers.Default) {
                    layer.markResetPending(conversationId, "1111", 1, 100L)
                },
                async(Dispatchers.Default) {
                    secondLayer.markResetPending(conversationId, "2222", 2, 200L)
                },
            ).awaitAll()
        }

        layer = newLayer()
        repeat(20) { index ->
            val reset = offMain {
                layer.getConversationState("convo-race-$index")
            }!!
            assertEquals(2, reset.resetGeneration)
            assertEquals("2222", reset.newGroupId)
        }
    }

    @Test
    fun `database reset CAS commits highest generation without platform mutex`() = runTest {
        repeat(20) { index ->
            val conversationId = "convo-db-race-$index"
            insertConversation(id = conversationId)
            listOf(
                async(Dispatchers.Default) {
                    db.conversationDao().setResetPendingForUser(
                        conversationID = conversationId,
                        userDID = "did:plc:alice",
                        pendingNewGroupId = "1111",
                        pendingResetGeneration = 1,
                        pendingResetNotifiedAtMs = 100L,
                    )
                },
                async(Dispatchers.Default) {
                    db.conversationDao().setResetPendingForUser(
                        conversationID = conversationId,
                        userDID = "did:plc:alice",
                        pendingNewGroupId = "2222",
                        pendingResetGeneration = 2,
                        pendingResetNotifiedAtMs = 200L,
                    )
                },
            ).awaitAll()
        }

        repeat(20) { index ->
            val row = db.conversationDao().getConversation("convo-db-race-$index")!!
            assertTrue(row.resetPending)
            assertTrue(row.needsRejoin)
            assertEquals("reset_pending", row.orchestratorState)
            assertEquals(2, row.pendingResetGeneration)
            assertEquals("2222", row.pendingNewGroupId)
            assertEquals(200L, row.pendingResetNotifiedAtMs)
        }
    }

    @Test
    fun `delayed generation one completion cannot erase generation two from another layer`() = runTest {
        insertConversation()
        val generationOneLayer = layer
        val generationTwoLayer = newLayer()

        offMain { generationOneLayer.markResetPending("convo-1", "1111", 1, 100L) }
        offMain { generationTwoLayer.markResetPending("convo-1", "2222", 2, 200L) }
        assertFalse(
            offMain {
                generationOneLayer.completeResetPending("convo-1", 1, "1111", 8uL)
            },
        )

        layer = newLayer()
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("2222", reset.newGroupId)
        assertEquals(2, reset.resetGeneration)
        assertEquals(200L, reset.notifiedAtMs)
    }

    @Test
    fun `target mismatch cannot complete matching reset generation`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "2222", 2, 200L) }

        assertFalse(offMain { layer.completeResetPending("convo-1", 2, "3333", 8uL) })

        layer = newLayer()
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals(2, reset.resetGeneration)
        assertEquals("2222", reset.newGroupId)
        assertTrue(offMain { layer.needsRejoin("convo-1") })
        assertArrayEquals(
            "convo-1".toByteArray(),
            db.conversationDao().getConversation("convo-1")!!.groupId,
        )
    }

    @Test
    fun `completed generation high water rejects stale replay after newer completion`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "1111", 1, 100L)
            assertTrue(layer.completeResetPending("convo-1", 1, "1111", 8uL))
            layer.markResetPending("convo-1", "2222", 2, 200L)
            assertTrue(layer.completeResetPending("convo-1", 2, "2222", 9uL))
        }

        layer = newLayer()
        offMain { layer.markResetPending("convo-1", "1111", 1, 100L) }
        layer = newLayer()
        val row = db.conversationDao().getConversation("convo-1")!!
        assertFalse(row.resetPending)
        assertFalse(row.needsRejoin)
        assertEquals(2, row.lastKnownResetGeneration)
        assertArrayEquals(byteArrayOf(0x22, 0x22), row.groupId)
        assertEquals("active", offMain { layer.getConversationState("convo-1") }!!.state)
    }

    @Test
    fun `delete clear requires exact generation and never projects active`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "2222", 2, 200L) }

        assertFalse(offMain { layer.clearResetPendingForDelete("convo-1", 1) })
        assertEquals(
            "reset_pending",
            db.conversationDao().getConversation("convo-1")!!.orchestratorState,
        )
        assertTrue(offMain { layer.clearResetPendingForDelete("convo-1", 2) })

        val row = db.conversationDao().getConversation("convo-1")!!
        assertFalse(row.resetPending)
        assertNull(row.pendingNewGroupId)
        assertNull(row.pendingResetGeneration)
        assertNull(row.pendingResetNotifiedAtMs)
        assertTrue(row.needsRejoin)
        assertEquals("needs_rejoin", row.orchestratorState)
        assertArrayEquals("convo-1".toByteArray(), row.groupId)

        layer = newLayer()
        assertEquals("needs_rejoin", offMain { layer.getConversationState("convo-1") }!!.state)
        assertTrue(offMain { layer.needsRejoin("convo-1") })
    }

    @Test
    fun `stale active tag cannot erase a committed reset from another layer`() = runTest {
        insertConversation()
        val staleLayer = layer
        val resetLayer = newLayer()

        offMain { resetLayer.markResetPending("convo-1", "2222", 2, 200L) }
        offMain { staleLayer.setConversationState("convo-1", "active") }

        layer = newLayer()
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals(2, reset.resetGeneration)
        assertEquals("2222", reset.newGroupId)
    }

    @Test
    fun `equal generation with conflicting notification time fails closed`() = runTest {
        insertConversation()
        val conflictingLayer = newLayer()
        offMain { layer.markResetPending("convo-1", "2222", 2, 200L) }

        storageFailure {
            conflictingLayer.markResetPending("convo-1", "2222", 2, 201L)
        }

        layer = newLayer()
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals(200L, reset.notifiedAtMs)
    }

    @Test
    fun `partial persisted reset is rejected before a newer mark can replace it`() = runTest {
        insertConversation(
            resetPending = true,
            pendingGroup = "2222",
            pendingGeneration = 2,
            notifiedAtMs = null,
        )

        storageFailure {
            layer.markResetPending("convo-1", "3333", 3, 300L)
        }

        val row = db.conversationDao().getConversation("convo-1")!!
        assertTrue(row.resetPending)
        assertEquals("2222", row.pendingNewGroupId)
        assertEquals(2, row.pendingResetGeneration)
        assertNull(row.pendingResetNotifiedAtMs)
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
    fun `set state rejects missing and cross tenant rows for reads and writes`() = runTest {
        insertConversation()

        storageFailure { layer.setConversationState("missing", "active") }
        storageFailure { layer.getConversationState("missing") }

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
    fun `set quarantined preserves reset payload beneath overlay after restart`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "c0ffee", 9, 99L)
            layer.setConversationState("convo-1", "quarantined")
            layer.markQuarantined("convo-1", "peer_bad_commit", 100L)
        }

        layer = newLayer()
        val quarantined = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("quarantined", quarantined.state)
        assertEquals("c0ffee", quarantined.newGroupId)
        assertEquals(9, quarantined.resetGeneration)
        assertEquals(99L, quarantined.notifiedAtMs)

        offMain { layer.clearQuarantine("convo-1") }
        val reset = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("reset_pending", reset.state)
        assertEquals("c0ffee", reset.newGroupId)
    }

    @Test
    fun `clearing rejoin flag preserves quarantine and reset overlay`() = runTest {
        insertConversation()
        offMain {
            layer.markResetPending("convo-1", "decafe", 10, 101L)
            layer.markQuarantined("convo-1", "repeated_framing_failures", 102L)
            layer.markNeedsRejoin("convo-1")
            layer.clearRejoinFlag("convo-1")
        }

        layer = newLayer()
        val quarantined = offMain { layer.getConversationState("convo-1") }!!
        assertEquals("quarantined", quarantined.state)
        assertEquals("decafe", quarantined.newGroupId)
        assertTrue(offMain { layer.needsRejoin("convo-1") })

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
        storageFailure { layer.completeResetPending("convo-1", 1, "aa", 8uL) }
        storageFailure { layer.clearResetPendingForDelete("convo-1", 1) }
        storageFailure { layer.markQuarantined("convo-1", "peer_bad_commit", 3L) }
        storageFailure { layer.clearQuarantine("convo-1") }
        storageFailure { layer.storePendingMessage("convo-1", "message-1") }
        storageFailure {
            layer.storeSequencerReceipt(
                FfiSequencerReceipt(
                    convoId = "convo-1",
                    epoch = 7,
                    sequencerTerm = 8uL,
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

        db.conversationDao().insertConversation(
            db.conversationDao().getConversation("convo-1")!!.copy(
                resetPending = false,
                pendingNewGroupId = null,
                pendingResetGeneration = null,
                pendingResetNotifiedAtMs = null,
                isQuarantined = true,
                quarantineReasonTag = "unknown_reason",
                quarantineSinceMs = 42L,
            ),
        )
        storageFailure { layer.getConversationState("convo-1") }
    }

    @Test
    fun `restart rejects reset tuple without recovery route or matching high water`() = runTest {
        insertConversation()
        offMain { layer.markResetPending("convo-1", "aabb", 3, 42L) }
        val committed = db.conversationDao().getConversation("convo-1")!!

        db.conversationDao().insertConversation(committed.copy(needsRejoin = false))
        layer = newLayer()
        storageFailure { layer.getConversationState("convo-1") }

        db.conversationDao().insertConversation(
            committed.copy(needsRejoin = true, lastKnownResetGeneration = 2),
        )
        layer = newLayer()
        storageFailure { layer.getConversationState("convo-1") }
    }

    @Test
    fun `sequencer receipt term and bytes survive restart with tenant isolation`() = runTest {
        insertConversation()
        val receipt = FfiSequencerReceipt(
            convoId = "convo-1",
            epoch = 7,
            sequencerTerm = ULong.MAX_VALUE,
            commitHash = byteArrayOf(0, 0x80.toByte(), 0xff.toByte()),
            sequencerDid = "did:web:seq",
            issuedAt = Long.MIN_VALUE,
            signature = byteArrayOf(0xff.toByte(), 0, 0x7f),
        )
        offMain { layer.storeSequencerReceipt(receipt) }
        layer = newLayer()
        val loaded = offMain { layer.getSequencerReceipts("convo-1", 7) }.single()
        assertEquals(ULong.MAX_VALUE, loaded.sequencerTerm)
        assertTrue(receipt.commitHash.contentEquals(loaded.commitHash))
        assertTrue(receipt.signature.contentEquals(loaded.signature))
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
