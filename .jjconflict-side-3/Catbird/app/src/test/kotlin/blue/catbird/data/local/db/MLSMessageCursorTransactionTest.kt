package blue.catbird.data.local.db

import android.os.Build
import androidx.room.Room
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSMessageCursorTransactionTest {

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
    fun `message batch rolls back when cursor persist is interrupted`() = runTest {
        val conversation = conversation()
        db.conversationDao().insertConversation(conversation)
        db.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_last_synced_seq_update
            BEFORE UPDATE OF lastSyncedSeq ON conversations
            BEGIN
                SELECT RAISE(ABORT, 'simulated cursor persist interruption');
            END
            """.trimIndent(),
        )

        try {
            db.messageDao().insertMessagesAndUpdateLastSyncedSeq(
                messages = listOf(message()),
                ownerUserDID = conversation.currentUserDID,
                conversationID = conversation.conversationID,
                lastSyncedSeq = 42L,
                updatedAt = Date(1_000L),
            )
            fail("Expected cursor update trigger to abort the transaction")
        } catch (_: Exception) {
            // Expected: the cursor write failed after the message insert step.
        }

        assertNull(db.messageDao().getMessage("msg-1"))
        assertEquals(0L, db.conversationDao().getConversation("convo-1")?.lastSyncedSeq)
    }

    private fun conversation(): ConversationEntity =
        ConversationEntity(
            conversationID = "convo-1",
            currentUserDID = "did:plc:test",
            groupId = ByteArray(32) { 0x01 },
            epoch = 1L,
            createdAt = Date(0L),
            updatedAt = Date(0L),
        )

    private fun message(): MessageEntity =
        MessageEntity(
            messageID = "msg-1",
            currentUserDID = "did:plc:test",
            conversationID = "convo-1",
            senderDID = "did:plc:sender",
            ciphertext = byteArrayOf(1, 2, 3),
            sentAt = Date(100L),
            epoch = 1L,
            sequenceNumber = 42L,
        )
}
