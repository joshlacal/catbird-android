package blue.catbird.data.local.db

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.entity.SequencerReceiptEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class SequencerReceiptDaoTest {

    private lateinit var db: MLSDatabase
    private lateinit var dao: blue.catbird.data.local.db.dao.SequencerReceiptDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MLSDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        dao = db.sequencerReceiptDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun receipt(
        tenantKey: String = "tenant-a",
        convoId: String = "convo-1",
        epoch: Int = 1,
        sequencerTerm: Long = 9L,
        commitHash: ByteArray = byteArrayOf(0x01, 0x02, 0x03),
        sequencerDid: String = "did:web:mlschat.catbird.blue",
        issuedAt: Long = 1_700_000_000_000L,
        signature: ByteArray = ByteArray(64) { it.toByte() },
    ) = SequencerReceiptEntity(
        tenantKey = tenantKey,
        convoId = convoId,
        epoch = epoch,
        sequencerTerm = sequencerTerm,
        commitHash = commitHash,
        sequencerDid = sequencerDid,
        issuedAt = issuedAt,
        signature = signature,
    )

    @Test
    fun `insert then getByConvo round-trips with ByteArray fidelity`() = runTest {
        val commitHash = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
        val signature = ByteArray(64) { (255 - it).toByte() }
        assertTrue(dao.insertIgnore(
            receipt(commitHash = commitHash, signature = signature, epoch = 5, issuedAt = 42L),
        ) != -1L)

        val loaded = dao.getByConvo("tenant-a", "convo-1", null)
        assertEquals(1, loaded.size)
        val row = loaded.single()
        assertEquals("convo-1", row.convoId)
        assertEquals(5, row.epoch)
        assertEquals(9L, row.sequencerTerm)
        assertEquals("did:web:mlschat.catbird.blue", row.sequencerDid)
        assertEquals(42L, row.issuedAt)
        // ByteArray columns must survive the BLOB round-trip byte-for-byte.
        assertArrayEquals(commitHash, row.commitHash)
        assertArrayEquals(signature, row.signature)
    }

    @Test
    fun `sinceEpoch filters out earlier epochs`() = runTest {
        assertTrue(dao.insertIgnore(receipt(epoch = 1, commitHash = byteArrayOf(1))) != -1L)
        assertTrue(dao.insertIgnore(receipt(epoch = 2, commitHash = byteArrayOf(2))) != -1L)
        assertTrue(dao.insertIgnore(receipt(epoch = 3, commitHash = byteArrayOf(3))) != -1L)

        assertEquals(3, dao.getByConvo("tenant-a", "convo-1", null).size)
        assertEquals(3, dao.getByConvo("tenant-a", "convo-1", 1).size)
        val fromTwo = dao.getByConvo("tenant-a", "convo-1", 2)
        assertEquals(listOf(2, 3), fromTwo.map { it.epoch })
    }

    @Test
    fun `distinct commit hashes at same epoch coexist (equivocation signal preserved)`() = runTest {
        // Two receipts for the SAME (convo, epoch) with DIFFERENT commit hashes
        // are exactly the sequencer-equivocation signal — the composite PK must
        // keep them as separate rows so the Rust check can compare them.
        assertTrue(
            dao.insertIgnore(receipt(epoch = 7, commitHash = byteArrayOf(0xAA.toByte()))) != -1L,
        )
        assertTrue(
            dao.insertIgnore(receipt(epoch = 7, commitHash = byteArrayOf(0xBB.toByte()))) != -1L,
        )

        val rows = dao.getByConvo("tenant-a", "convo-1", 7)
        assertEquals(2, rows.size)
        assertTrue(rows.any { it.commitHash.contentEquals(byteArrayOf(0xAA.toByte())) })
        assertTrue(rows.any { it.commitHash.contentEquals(byteArrayOf(0xBB.toByte())) })
    }

    @Test
    fun `same exact key never replaces authenticated signed content`() = runTest {
        val hash = byteArrayOf(0x11, 0x22)
        assertTrue(dao.insertIgnore(receipt(epoch = 3, commitHash = hash, issuedAt = 100L)) != -1L)
        assertEquals(
            -1L,
            dao.insertIgnore(
                receipt(
                    epoch = 3,
                    commitHash = hash,
                    issuedAt = 200L,
                    signature = byteArrayOf(9, 9, 9),
                ),
            ),
        )

        val rows = dao.getByConvo("tenant-a", "convo-1", null)
        assertEquals(1, rows.size)
        assertEquals(100L, rows.single().issuedAt)
        assertArrayEquals(ByteArray(64) { it.toByte() }, rows.single().signature)
    }

    @Test
    fun `deleteByConvo removes only the target conversation`() = runTest {
        assertTrue(
            dao.insertIgnore(receipt(convoId = "convo-1", epoch = 1, commitHash = byteArrayOf(1))) != -1L,
        )
        assertTrue(
            dao.insertIgnore(receipt(convoId = "convo-1", epoch = 2, commitHash = byteArrayOf(2))) != -1L,
        )
        assertTrue(
            dao.insertIgnore(receipt(convoId = "convo-2", epoch = 1, commitHash = byteArrayOf(3))) != -1L,
        )

        dao.deleteByConvo("tenant-a", "convo-1")

        assertTrue(dao.getByConvo("tenant-a", "convo-1", null).isEmpty())
        assertEquals(1, dao.getByConvo("tenant-a", "convo-2", null).size)
    }

    @Test
    fun `same conversation and receipt bytes are isolated by tenant`() = runTest {
        val hash = byteArrayOf(0x44)
        assertTrue(
            dao.insertIgnore(
                receipt(tenantKey = "tenant-a", commitHash = hash, sequencerTerm = 1L),
            ) != -1L,
        )
        assertTrue(
            dao.insertIgnore(
                receipt(tenantKey = "tenant-b", commitHash = hash, sequencerTerm = 1L),
            ) != -1L,
        )

        assertEquals(1, dao.getByConvo("tenant-a", "convo-1", null).size)
        assertEquals(1, dao.getByConvo("tenant-b", "convo-1", null).size)
        dao.deleteByConvo("tenant-a", "convo-1")
        assertTrue(dao.getByConvo("tenant-a", "convo-1", null).isEmpty())
        assertEquals(1, dao.getByConvo("tenant-b", "convo-1", null).size)
    }

    @Test
    fun `sequencer term preserves all unsigned bits and participates in identity`() = runTest {
        val unsignedMaxBits = ULong.MAX_VALUE.toLong()
        val hash = byteArrayOf(0x55)
        assertTrue(dao.insertIgnore(receipt(sequencerTerm = 1L, commitHash = hash)) != -1L)
        assertTrue(
            dao.insertIgnore(receipt(sequencerTerm = unsignedMaxBits, commitHash = hash)) != -1L,
        )

        val rows = dao.getByConvo("tenant-a", "convo-1", null)
        assertEquals(2, rows.size)
        assertTrue(rows.any { it.sequencerTerm.toULong() == 1uL })
        assertTrue(rows.any { it.sequencerTerm.toULong() == ULong.MAX_VALUE })
    }
}
