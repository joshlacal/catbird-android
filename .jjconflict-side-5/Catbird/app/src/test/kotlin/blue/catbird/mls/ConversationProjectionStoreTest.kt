package blue.catbird.mls

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationAliasEntity
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.EpochKeyEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.PendingLocalDeleteEntity
import blue.catbird.data.local.db.entity.PendingMessageEntity
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.data.local.db.entity.RecoveryBackoffEntity
import blue.catbird.data.local.db.entity.SequencerReceiptEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ConversationProjectionStoreTest {
    private lateinit var database: MLSDatabase
    private lateinit var store: ConversationProjectionStore

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MLSDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        store = ConversationProjectionStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `raw alias retirement preserves every child and immutable message binding`() = runTest {
        val raw = conversation(RAW_ID, "010203".toByteArray(), epoch = 7L)
        database.conversationDao().insertConversationAbort(raw)
        database.messageDao().insertMessage(
            MessageEntity(
                messageID = "message-1",
                currentUserDID = OWNER,
                conversationID = RAW_ID,
                senderDID = "did:plc:bob",
                sentAt = Date(20L),
                epoch = 7L,
                sequenceNumber = 1L,
                payloadEncrypted = byteArrayOf(9, 8, 7),
                entryHmac = byteArrayOf(6),
            ),
        )
        database.memberDao().insertMemberAbort(
            MemberEntity(
                memberID = "$RAW_ID:DID:PLC:BOB",
                conversationID = RAW_ID,
                currentUserDID = OWNER,
                did = "DID:PLC:BOB",
                handle = "bob.test",
                displayName = "Bob",
                avatar = "https://example.invalid/bob.jpg",
                leafIndex = 1,
                credentialData = byteArrayOf(4),
                signaturePublicKey = byteArrayOf(5),
                addedAt = Date(5L),
                updatedAt = Date(10L),
                role = MemberEntity.ROLE_ADMIN,
            ),
        )
        database.epochKeyDao().insertEpochKey(
            EpochKeyEntity(
                epochKeyID = "$RAW_ID:7",
                conversationID = RAW_ID,
                currentUserDID = OWNER,
                epoch = 7L,
                keyMaterial = byteArrayOf(3, 2, 1),
                createdAt = Date(5L),
            ),
        )
        database.membershipEventDao().insert(
            MembershipEventEntity(
                id = "event-1",
                conversationID = RAW_ID,
                currentUserDID = OWNER,
                memberDID = "did:plc:bob",
                eventType = MembershipEventEntity.EVENT_JOINED,
                timestamp = Date(5L),
                epoch = 7L,
            ),
        )
        database.reactionDao().insertReaction(
            ReactionEntity(
                messageId = "message-1",
                conversationId = RAW_ID,
                senderDid = "did:plc:bob",
                emoji = "👍",
                action = "add",
                createdAt = Date(21L),
            ),
        )
        database.pendingMessageDao().insert(
            PendingMessageEntity(
                messageId = "pending-1",
                conversationId = RAW_ID,
                plaintextHash = "hash",
                createdAt = 30L,
            ),
        )
        database.recoveryStateDao().upsertBackoff(
            RecoveryBackoffEntity(
                ownerUserDID = OWNER,
                conversationId = RAW_ID,
                failedRejoinCount = 2,
                lastAttemptAtMs = 40L,
                quarantinedUntilMs = 50L,
            ),
        )
        database.recoveryStateDao().upsertPendingLocalDelete(
            PendingLocalDeleteEntity(
                ownerUserDID = OWNER,
                conversationId = RAW_ID,
                groupIdHex = "010203",
                markedAtMs = 60L,
            ),
        )
        database.sequencerReceiptDao().insertIgnore(
            SequencerReceiptEntity(
                tenantKey = tenantKey(OWNER),
                convoId = RAW_ID,
                epoch = 7,
                sequencerTerm = 0L,
                commitHash = byteArrayOf(7),
                sequencerDid = "did:web:seq",
                issuedAt = 70L,
                signature = byteArrayOf(8),
            ),
        )

        val canonical = conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 8L)
        val result = store.retireRawAlias(
            ownerUserDID = OWNER,
            rawAliasID = RAW_ID,
            canonical = canonical,
            expectedIncarnationEpoch = 7L,
            expectedResetGeneration = 0,
            retiredAtMs = 100L,
        )

        assertEquals(AliasRetirementResult.Retired, result)
        assertNull(database.conversationDao().getConversation(RAW_ID))
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            database.conversationDao().getConversation(CANONICAL_ID)!!.groupId,
        )
        val alias = database.conversationAliasDao().findByAliasID(OWNER, RAW_ID).single()
        assertEquals(CANONICAL_ID, alias.canonicalConversationID)
        assertEquals(7L, alias.incarnationEpoch)

        val message = database.messageDao().getMessage("message-1")!!
        assertEquals(CANONICAL_ID, message.conversationID)
        assertEquals(RAW_ID, message.cryptoBindingConversationID)
        assertArrayEquals(byteArrayOf(9, 8, 7), message.payloadEncrypted)
        assertArrayEquals(byteArrayOf(6), database.messageDao().findLastHmac(OWNER, RAW_ID))

        val member = database.memberDao().getMembersList(CANONICAL_ID).single()
        assertEquals("$CANONICAL_ID:did:plc:bob", member.memberID)
        assertEquals("did:plc:bob", member.did)
        assertEquals("Bob", member.displayName)
        assertArrayEquals(byteArrayOf(4), member.credentialData)
        assertArrayEquals(byteArrayOf(5), member.signaturePublicKey)
        assertEquals(MemberEntity.ROLE_ADMIN, member.role)
        assertTrue(member.isActive)

        val epoch = database.epochKeyDao().getEpochKeyForEpoch(CANONICAL_ID, 7L)!!
        assertArrayEquals(byteArrayOf(3, 2, 1), epoch.keyMaterial)
        assertEquals(1, rowCount("membership_events", "conversationID", CANONICAL_ID))
        assertEquals(1, rowCount("reactions", "conversationId", CANONICAL_ID))
        assertEquals(1, rowCount("pending_messages", "conversationId", CANONICAL_ID))
        assertNotNull(database.recoveryStateDao().getBackoff(OWNER, CANONICAL_ID))
        assertNull(database.recoveryStateDao().getBackoff(OWNER, RAW_ID))
        assertNotNull(database.recoveryStateDao().getPendingLocalDelete(OWNER, CANONICAL_ID))
        assertNull(database.recoveryStateDao().getPendingLocalDelete(OWNER, RAW_ID))
        assertEquals(
            1,
            database.sequencerReceiptDao().getByConvo(tenantKey(OWNER), CANONICAL_ID, null).size,
        )

        assertEquals(
            AliasRetirementResult.AlreadyRetired,
            store.retireRawAlias(
                ownerUserDID = OWNER,
                rawAliasID = RAW_ID,
                canonical = canonical,
                expectedIncarnationEpoch = 7L,
                expectedResetGeneration = 0,
                retiredAtMs = 200L,
            ),
        )
    }

    @Test
    fun `authoritative snapshot collapses a preexisting stable plus raw duplicate`() = runTest {
        val raw = conversation(RAW_ID, "010203".toByteArray(), epoch = 7L)
        val canonical = conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L)
        database.conversationDao().insertConversationAbort(raw)
        database.conversationDao().insertConversationAbort(canonical)
        database.messageDao().insertMessage(
            MessageEntity(
                messageID = "message-duplicate",
                currentUserDID = OWNER,
                conversationID = RAW_ID,
                senderDID = "did:plc:bob",
                sentAt = Date(20L),
                epoch = 7L,
                sequenceNumber = 1L,
                payloadEncrypted = byteArrayOf(9),
            ),
        )

        assertEquals(AliasRetirementResult.Retired, store.adoptServerSnapshot(canonical))

        assertNull(database.conversationDao().getConversation(RAW_ID))
        assertNotNull(database.conversationDao().getConversation(CANONICAL_ID))
        assertEquals(
            CANONICAL_ID,
            database.conversationAliasDao().findByAliasID(OWNER, RAW_ID).single()
                .canonicalConversationID,
        )
        val message = database.messageDao().getMessage("message-duplicate")!!
        assertEquals(CANONICAL_ID, message.conversationID)
        assertEquals(RAW_ID, message.cryptoBindingConversationID)
    }

    @Test
    fun `authoritative snapshot normalizes an exact stable legacy group encoding`() = runTest {
        database.conversationDao().insertConversationAbort(
            conversation(CANONICAL_ID, "010203".toByteArray(), epoch = 7L),
        )

        assertNull(
            store.adoptServerSnapshot(
                conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L),
            ),
        )
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            database.conversationDao().getConversation(CANONICAL_ID)!!.groupId,
        )
    }

    @Test
    fun `unretired raw projection is available only to its exact owner for internal recovery`() = runTest {
        database.conversationDao().insertConversationAbort(
            conversation(RAW_ID, "010203".toByteArray(), epoch = 7L),
        )

        val ownerResolution = store.resolveStableOrAlias(OWNER, RAW_ID, allowAlias = true)
        assertTrue(ownerResolution is ConversationResolution.Resolved)
        assertTrue(
            store.resolveStableOrAlias("did:plc:mallory", RAW_ID, allowAlias = true) is
                ConversationResolution.Ambiguous,
        )
        assertEquals(
            ConversationResolution.Missing,
            store.resolveStableOrAlias(OWNER, RAW_ID, allowAlias = false),
        )
    }

    @Test
    fun `alias read fails closed when one owner and alias have conflicting group authority`() = runTest {
        database.conversationDao().insertConversationAbort(
            conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L),
        )
        database.conversationAliasDao().insert(
            alias(ConversationAliasEntity.KIND_RAW, byteArrayOf(1, 2, 3), resetGeneration = 0),
        )
        database.conversationAliasDao().insert(
            alias(
                ConversationAliasEntity.KIND_HISTORICAL,
                byteArrayOf(4, 5, 6),
                resetGeneration = 1,
            ),
        )

        assertTrue(
            store.resolveStableOrAlias(OWNER, RAW_ID, allowAlias = true) is
                ConversationResolution.Ambiguous,
        )
    }

    @Test
    fun `snapshot refuses to retire a reset pending raw projection`() = runTest {
        database.conversationDao().insertConversationAbort(
            conversation(RAW_ID, "010203".toByteArray(), epoch = 7L).copy(
                resetPending = true,
                resetPendingTargetGroupId = "040506",
                resetPendingGeneration = 1,
                pendingResetNotifiedAtMs = 10L,
                resetGeneration = 1,
            ),
        )
        val canonical = conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L).copy(
            resetGeneration = 1,
        )

        val result = store.adoptServerSnapshot(canonical)

        assertTrue(result is AliasRetirementResult.FenceMismatch)
        assertNotNull(database.conversationDao().getConversation(RAW_ID))
        assertNull(database.conversationDao().getConversation(CANONICAL_ID))
        assertTrue(database.conversationAliasDao().findByAliasID(OWNER, RAW_ID).isEmpty())
    }

    @Test
    fun `conflicting epoch secrets roll back canonical parent alias and child moves`() = runTest {
        val raw = conversation(RAW_ID, "010203".toByteArray(), epoch = 7L)
        val canonical = conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L)
        database.conversationDao().insertConversationAbort(raw)
        database.conversationDao().insertConversationAbort(canonical)
        database.epochKeyDao().insertEpochKey(epochKey("raw-key", RAW_ID, byteArrayOf(1)))
        database.epochKeyDao().insertEpochKey(epochKey("canonical-key", CANONICAL_ID, byteArrayOf(2)))

        assertThrows(ProjectionIntegrityException::class.java) {
            kotlinx.coroutines.runBlocking {
                store.retireRawAlias(
                    ownerUserDID = OWNER,
                    rawAliasID = RAW_ID,
                    canonical = canonical,
                    expectedIncarnationEpoch = 7L,
                    expectedResetGeneration = 0,
                    retiredAtMs = 100L,
                )
            }
        }

        assertNotNull(database.conversationDao().getConversation(RAW_ID))
        assertNotNull(database.conversationDao().getConversation(CANONICAL_ID))
        assertTrue(database.conversationAliasDao().findByAliasID(OWNER, RAW_ID).isEmpty())
        assertNotNull(database.epochKeyDao().getEpochKey("raw-key"))
        assertNotNull(database.epochKeyDao().getEpochKey("canonical-key"))
    }

    @Test
    fun `reset completion records predecessor alias and never clears pending delete intent`() = runTest {
        database.conversationDao().insertConversationAbort(
            conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L).copy(
                resetPending = true,
                needsRejoin = true,
                resetPendingTargetGroupId = "040506",
                resetPendingGeneration = 2,
                pendingResetNotifiedAtMs = 90L,
                resetGeneration = 2,
                orchestratorState = "reset_pending",
            ),
        )
        database.recoveryStateDao().upsertPendingLocalDelete(
            PendingLocalDeleteEntity(
                ownerUserDID = OWNER,
                conversationId = CANONICAL_ID,
                groupIdHex = "010203",
                markedAtMs = 80L,
            ),
        )

        assertTrue(
            store.completeResetWithHistoricalAlias(
                ownerUserDID = OWNER,
                canonicalConversationID = CANONICAL_ID,
                expectedGeneration = 2,
                expectedNewGroupIdHex = "040506",
                landedEpoch = 9L,
                completedAtMs = 100L,
            ),
        )

        val updated = database.conversationDao().getConversation(CANONICAL_ID)!!
        assertArrayEquals(byteArrayOf(4, 5, 6), updated.groupId)
        assertEquals(9L, updated.epoch)
        assertFalse(updated.resetPending)
        val alias = database.conversationAliasDao()
            .findByAliasID(OWNER, "010203")
            .single()
        assertEquals("historical", alias.aliasKind)
        assertEquals(7L, alias.incarnationEpoch)
        assertNotNull(database.recoveryStateDao().getPendingLocalDelete(OWNER, CANONICAL_ID))
    }

    @Test
    fun `profile hydration updates only the authenticated member owner`() = runTest {
        val secondOwner = "did:plc:mallory"
        database.conversationDao().insertConversationAbort(
            conversation(CANONICAL_ID, byteArrayOf(1, 2, 3), epoch = 7L),
        )
        database.conversationDao().insertConversationAbort(
            conversation(SECOND_ID, byteArrayOf(4, 5, 6), epoch = 7L).copy(
                currentUserDID = secondOwner,
            ),
        )
        database.memberDao().insertMemberAbort(
            member(
                id = "alice-view-of-bob",
                conversationID = CANONICAL_ID,
                owner = OWNER,
            ),
        )
        database.memberDao().insertMemberAbort(
            member(
                id = "mallory-view-of-bob",
                conversationID = SECOND_ID,
                owner = secondOwner,
            ),
        )

        assertEquals(
            1,
            database.memberDao().updateProfileInfoByDidForUser(
                ownerUserDID = OWNER,
                did = "did:plc:bob",
                handle = "bob.test",
                displayName = "Bob",
                avatar = "https://example.invalid/bob.jpg",
                updatedAt = Date(100L),
            ),
        )

        assertEquals("Bob", database.memberDao().getMember("alice-view-of-bob")!!.displayName)
        assertNull(database.memberDao().getMember("mallory-view-of-bob")!!.displayName)
    }

    private fun conversation(id: String, groupId: ByteArray, epoch: Long): ConversationEntity =
        ConversationEntity(
            conversationID = id,
            currentUserDID = OWNER,
            groupId = groupId,
            epoch = epoch,
            title = "Bob",
            createdAt = Date(1L),
            updatedAt = Date(2L),
        )

    private fun epochKey(id: String, conversationID: String, secret: ByteArray) = EpochKeyEntity(
        epochKeyID = id,
        conversationID = conversationID,
        currentUserDID = OWNER,
        epoch = 7L,
        keyMaterial = secret,
        createdAt = Date(1L),
    )

    private fun member(
        id: String,
        conversationID: String,
        owner: String,
    ) = MemberEntity(
        memberID = id,
        conversationID = conversationID,
        currentUserDID = owner,
        did = "did:plc:bob",
        leafIndex = 0,
        addedAt = Date(1L),
        updatedAt = Date(1L),
    )

    private fun alias(
        kind: String,
        groupId: ByteArray,
        resetGeneration: Int,
    ) = ConversationAliasEntity(
        ownerUserDID = OWNER,
        aliasKind = kind,
        aliasID = RAW_ID,
        canonicalConversationID = CANONICAL_ID,
        groupId = groupId,
        incarnationEpoch = 7L,
        resetGeneration = resetGeneration,
        retiredAt = 100L,
    )

    private fun rowCount(table: String, column: String, value: String): Int =
        database.openHelper.writableDatabase
            .query("SELECT COUNT(*) FROM $table WHERE $column = ?", arrayOf(value))
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }

    private fun tenantKey(owner: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(owner.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val OWNER = "did:plc:alice"
        const val RAW_ID = "010203"
        const val CANONICAL_ID = "11111111-1111-4111-8111-111111111111"
        const val SECOND_ID = "22222222-2222-4222-8222-222222222222"
    }
}
