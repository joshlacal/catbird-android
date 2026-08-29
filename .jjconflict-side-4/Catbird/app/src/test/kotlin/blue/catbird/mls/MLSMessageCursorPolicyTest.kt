package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MLSMessageCursorPolicyTest {
    @Test
    fun unfilteredPullUsesStoredConversationCursorWhenRustCursorIsMissing() {
        assertEquals(
            "42",
            mlsEffectiveMessagesCursor(
                requestedCursor = null,
                storedLastSyncedSeq = 42,
                messageType = null,
                fromEpoch = null,
                toEpoch = null,
            ),
        )
    }

    @Test
    fun explicitRustCursorWinsOverStoredConversationCursor() {
        assertEquals(
            "7",
            mlsEffectiveMessagesCursor(
                requestedCursor = "7",
                storedLastSyncedSeq = 42,
                messageType = null,
                fromEpoch = null,
                toEpoch = null,
            ),
        )
    }

    @Test
    fun filteredCommitPullDoesNotUseStoredConversationCursor() {
        assertNull(
            mlsEffectiveMessagesCursor(
                requestedCursor = null,
                storedLastSyncedSeq = 42,
                messageType = "commit",
                fromEpoch = 1u,
                toEpoch = 2u,
            ),
        )
    }

    @Test
    fun currentEpochAppPullCanUseStoredConversationCursor() {
        assertEquals(
            "42",
            mlsEffectiveMessagesCursor(
                requestedCursor = null,
                storedLastSyncedSeq = 42,
                messageType = "app",
                fromEpoch = 6u,
                toEpoch = null,
            ),
        )
    }

    @Test
    fun unfilteredAndAppPullsPersistLastSyncedSeq() {
        assertTrue(mlsShouldPersistMessagesCursor(messageType = null, fromEpoch = null, toEpoch = null))
        assertTrue(mlsShouldPersistMessagesCursor(messageType = "app", fromEpoch = 6u, toEpoch = null))
        assertFalse(mlsShouldPersistMessagesCursor(messageType = "commit", fromEpoch = null, toEpoch = null))
        assertFalse(mlsShouldPersistMessagesCursor(messageType = null, fromEpoch = 1u, toEpoch = 2u))
    }
}
