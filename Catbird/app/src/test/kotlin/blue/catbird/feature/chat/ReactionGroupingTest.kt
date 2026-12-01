package blue.catbird.feature.chat

import blue.catbird.data.local.db.entity.ReactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class ReactionGroupingTest {

    @Test
    fun testGroupReactionsByMessageId() {
        val date = Date()
        val reactions = listOf(
            ReactionEntity(id = 1, messageId = "msg1", conversationId = "convo1", senderDid = "did1", emoji = "👍", action = "add", createdAt = date),
            ReactionEntity(id = 2, messageId = "msg1", conversationId = "convo1", senderDid = "did2", emoji = "👍", action = "add", createdAt = date),
            ReactionEntity(id = 3, messageId = "msg2", conversationId = "convo1", senderDid = "did1", emoji = "❤️", action = "add", createdAt = date)
        )

        val grouped = groupReactions(reactions)

        assertEquals(2, grouped.size)
        assertEquals(2, grouped["msg1"]?.size)
        assertEquals(1, grouped["msg2"]?.size)
        assertEquals("msg1", grouped["msg1"]?.get(0)?.messageId)
        assertEquals("msg2", grouped["msg2"]?.get(0)?.messageId)
    }

    @Test
    fun testGroupReactionsByEmojiAndCounts() {
        val date = Date()
        val msgReactions = listOf(
            ReactionEntity(id = 1, messageId = "msg1", conversationId = "convo1", senderDid = "did1", emoji = "👍", action = "add", createdAt = date),
            ReactionEntity(id = 2, messageId = "msg1", conversationId = "convo1", senderDid = "did2", emoji = "👍", action = "add", createdAt = date),
            ReactionEntity(id = 3, messageId = "msg1", conversationId = "convo1", senderDid = "did3", emoji = "❤️", action = "add", createdAt = date)
        )

        // Own reaction is did1
        val groupedForDid1 = groupReactionsByEmoji(msgReactions, ownDid = "did1")
        assertEquals(2, groupedForDid1.size)

        val thumbsUpDid1 = groupedForDid1.first { it.emoji == "👍" }
        assertEquals(2, thumbsUpDid1.count)
        assertTrue(thumbsUpDid1.hasReacted)

        val heartDid1 = groupedForDid1.first { it.emoji == "❤️" }
        assertEquals(1, heartDid1.count)
        assertFalse(heartDid1.hasReacted)

        // Own reaction is did3
        val groupedForDid3 = groupReactionsByEmoji(msgReactions, ownDid = "did3")
        val thumbsUpDid3 = groupedForDid3.first { it.emoji == "👍" }
        assertEquals(2, thumbsUpDid3.count)
        assertFalse(thumbsUpDid3.hasReacted)

        val heartDid3 = groupedForDid3.first { it.emoji == "❤️" }
        assertEquals(1, heartDid3.count)
        assertTrue(heartDid3.hasReacted)

        // Own reaction is did4 (no reactions)
        val groupedForDid4 = groupReactionsByEmoji(msgReactions, ownDid = "did4")
        val thumbsUpDid4 = groupedForDid4.first { it.emoji == "👍" }
        assertEquals(2, thumbsUpDid4.count)
        assertFalse(thumbsUpDid4.hasReacted)

        val heartDid4 = groupedForDid4.first { it.emoji == "❤️" }
        assertEquals(1, heartDid4.count)
        assertFalse(heartDid4.hasReacted)
    }

    @Test
    fun testGroupReactionsByEmojiMatchesCanonicalDidAcrossSiblingDeviceFragments() {
        val date = Date()
        val msgReactions = listOf(
            ReactionEntity(
                id = 1,
                messageId = "msg1",
                conversationId = "convo1",
                senderDid = "did:plc:alice#device-a",
                emoji = "🔥",
                action = "add",
                createdAt = date,
            ),
            ReactionEntity(
                id = 2,
                messageId = "msg1",
                conversationId = "convo1",
                senderDid = "did:plc:alice#device-b",
                emoji = "🔥",
                action = "add",
                createdAt = date,
            ),
            ReactionEntity(
                id = 3,
                messageId = "msg1",
                conversationId = "convo1",
                senderDid = "did:plc:bob#device-1",
                emoji = "🔥",
                action = "add",
                createdAt = date,
            ),
        )

        val groupedForAlice = groupReactionsByEmoji(msgReactions, ownDid = "did:plc:alice")
        assertEquals(1, groupedForAlice.size)
        val fireGroup = groupedForAlice.single()
        assertEquals("Sibling device leaves for the same DID must deduplicate to 1 per user", 2, fireGroup.count)
        assertTrue("Bare ownDid must match reaction authored by sibling #deviceId leaf", fireGroup.hasReacted)
    }
}
