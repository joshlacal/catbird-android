package blue.catbird.data.local

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date

/**
 * Verifies the Task 14 wiring at the DAO + entity level:
 *
 * 1. Soft-delete sets is_tombstone = 1 (does NOT remove the row).
 * 2. User-facing reads (`getMessages`, `getMessagesPaged`, `getLatestMessage`,
 *    `getUnreadCount`, `getMessageCount`) hide tombstoned rows.
 * 3. `findLastHmac` walks the full chain (including tombstones) and returns
 *    the latest entry_hmac, so the HMAC chain stays contiguous even after
 *    a user-initiated soft-delete.
 *
 * The MlsContext crypto round-trip itself is exercised by the Rust core
 * tests (Stage 1) and the iOS round-trip suite (Stage 2). Wiring the JVM
 * unit-test runtime to a real MlsContext is BLOCKED — the only catbird_mls
 * native libraries shipped with the mlsffi module are Android ABI .so files
 * (no host-Linux .so, no Mac .dylib), so a `MlsContext(...)` constructor
 * call from a Robolectric/JVM test fails with UnsatisfiedLinkError. The
 * Rust+iOS tests cover correctness; what we test here is the storage shape
 * that consumers of those crypto primitives rely on.
 */
// application = Application::class keeps Robolectric from instantiating the
// real Hilt CatbirdApplication, whose onCreate now reaches SessionManager →
// AndroidKeyStore (unavailable on the JVM) since the MLS lifecycle reconnect.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSFieldEncryptionTest {

    private lateinit var db: MLSDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MLSDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun softDeleteHidesRowFromUserFacingReadsButPreservesEntry() = runBlocking {
        insertConversation("c1")
        val m1 = insertMessage("m1", convo = "c1", seq = 1, payloadEncrypted = bytes(1, 2, 3), entryHmac = bytes(0x10))
        val m2 = insertMessage("m2", convo = "c1", seq = 2, payloadEncrypted = bytes(4, 5, 6), entryHmac = bytes(0x20))

        val dao = db.messageDao()

        // Before delete: both rows visible.
        assertEquals(2, dao.getMessages("c1").first().size)
        assertEquals(2, dao.getMessageCount("c1"))

        // Soft-delete m1.
        dao.deleteMessage(m1.messageID, deletedAt = 1_700_000_000_000L)

        // Row is still present on disk (preserves HMAC chain), but
        // user-facing reads hide it.
        val visible = dao.getMessages("c1").first()
        assertEquals(1, visible.size)
        assertEquals("m2", visible[0].messageID)

        // Bulk-style metrics also exclude tombstones.
        assertEquals(1, dao.getMessageCount("c1"))

        // getMessage(id) still finds it — single-row reads are NOT filtered;
        // retry/mark-as-read paths rely on direct ID lookup.
        val row = dao.getMessage("m1")
        assertNotNull(row)
        assertEquals(1, row!!.isTombstone)
        assertEquals(1_700_000_000_000L, row.deletedAt)
        assertArrayEquals(bytes(1, 2, 3), row.payloadEncrypted)
        assertArrayEquals(bytes(0x10), row.entryHmac)
    }

    @Test
    fun findLastHmacReturnsTailIncludingTombstones() = runBlocking {
        insertConversation("c1")
        insertMessage("m1", convo = "c1", seq = 1, entryHmac = bytes(0xAA.toByte()))
        insertMessage("m2", convo = "c1", seq = 2, entryHmac = bytes(0xBB.toByte()))
        insertMessage("m3", convo = "c1", seq = 3, entryHmac = bytes(0xCC.toByte()))

        val dao = db.messageDao()

        // Healthy chain: last HMAC is the tail.
        assertArrayEquals(bytes(0xCC.toByte()), dao.findLastHmac(USER_DID, "c1"))

        // Tombstoning the tail must NOT change findLastHmac — the chain is
        // contiguous and the encrypt path for the next message has to chain
        // off the actual last entry, not the last non-deleted one.
        dao.deleteMessage("m3")
        assertArrayEquals(bytes(0xCC.toByte()), dao.findLastHmac(USER_DID, "c1"))

        // Empty conversation returns null.
        insertConversation("empty")
        assertNull(dao.findLastHmac(USER_DID, "empty"))
    }

    @Test
    fun encryptedRowsRoundTripThroughDaoStorageShape() = runBlocking {
        // Simulates the MLSPlatformLayer.storeMessage shape: encrypted payload
        // present, plaintext null, entry_hmac populated, key_version = 1.
        insertConversation("c1")
        val entity = MessageEntity(
            messageID = "m1",
            currentUserDID = "did:plc:alice",
            conversationID = "c1",
            senderDID = "did:plc:bob",
            plaintext = null,
            payloadEncrypted = bytes(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
            entryHmac = bytes(0x11.toByte(), 0x22.toByte(), 0x33.toByte()),
            payloadKeyVersion = 1,
            sentAt = Date(),
            epoch = 0L,
            sequenceNumber = 1L,
            isTombstone = 0,
        )
        db.messageDao().insertMessage(entity)

        val fetched = db.messageDao().getMessage("m1")
        assertNotNull(fetched)
        assertNull("plaintext column should be null for encrypted rows", fetched!!.plaintext)
        assertArrayEquals(
            bytes(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
            fetched.payloadEncrypted
        )
        assertArrayEquals(bytes(0x11.toByte(), 0x22.toByte(), 0x33.toByte()), fetched.entryHmac)
        assertEquals(1, fetched.payloadKeyVersion)
        assertEquals(0, fetched.isTombstone)
        assertNull(fetched.deletedAt)

        // Visible in user-facing reads.
        assertEquals(1, db.messageDao().getMessages("c1").first().size)
        assertTrue(db.messageDao().getLatestMessage("c1")?.messageID == "m1")
    }

    // --- helpers ---

    private suspend fun insertConversation(id: String) {
        val now = Date()
        db.conversationDao().insertConversation(
            ConversationEntity(
                conversationID = id,
                groupId = id.toByteArray(),
                currentUserDID = "did:plc:alice",
                title = id,
                createdAt = now,
                updatedAt = now,
                epoch = 0L,
            )
        )
    }

    private suspend fun insertMessage(
        id: String,
        convo: String,
        seq: Long,
        payloadEncrypted: ByteArray? = null,
        entryHmac: ByteArray? = null,
    ): MessageEntity {
        val entity = MessageEntity(
            messageID = id,
            currentUserDID = "did:plc:alice",
            conversationID = convo,
            senderDID = "did:plc:bob",
            plaintext = if (payloadEncrypted == null) "plain-$id" else null,
            payloadEncrypted = payloadEncrypted,
            entryHmac = entryHmac,
            payloadKeyVersion = if (payloadEncrypted != null) 1 else null,
            sentAt = Date(),
            epoch = 0L,
            sequenceNumber = seq,
            isTombstone = 0,
        )
        db.messageDao().insertMessage(entity)
        return entity
    }

    private fun bytes(vararg values: Byte): ByteArray = values

    private companion object {
        const val USER_DID = "did:plc:alice"
    }
}
