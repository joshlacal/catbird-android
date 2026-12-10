package blue.catbird.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AccountShellEpochTrackerTest {

    @Test
    fun `first sign-in and repeated reads keep the shell`() {
        val tracker = AccountShellEpochTracker()
        val start = tracker.epochFor(null)
        assertEquals(start, tracker.epochFor("did:plc:alice"))
        assertEquals(start, tracker.epochFor("did:plc:alice"))
    }

    @Test
    fun `switching to another account rebuilds the shell`() {
        val tracker = AccountShellEpochTracker()
        val alice = tracker.epochFor("did:plc:alice")
        val bob = tracker.epochFor("did:plc:bob")
        assertNotEquals(alice, bob)
        assertEquals(bob, tracker.epochFor("did:plc:bob"))
    }

    @Test
    fun `sign-out keeps the shell, signing in as someone else rebuilds it`() {
        val tracker = AccountShellEpochTracker()
        val alice = tracker.epochFor("did:plc:alice")
        assertEquals(alice, tracker.epochFor(null))
        assertEquals("same account back: no rebuild", alice, tracker.epochFor("did:plc:alice"))
        tracker.epochFor(null)
        assertNotEquals(alice, tracker.epochFor("did:plc:bob"))
    }
}
