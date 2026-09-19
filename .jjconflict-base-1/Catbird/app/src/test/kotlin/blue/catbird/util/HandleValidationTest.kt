package blue.catbird.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandleValidationTest {

    @Test
    fun `valid subdomain succeeds`() {
        val result = validateServiceHandle("alice", "bsky.social")
        assertTrue(result.overall)
        assertTrue(result.handleChars)
        assertTrue(result.hyphenStartOrEnd)
        assertTrue(result.totalLength)
    }

    @Test
    fun `subdomain with hyphen inside succeeds`() {
        val result = validateServiceHandle("alice-bob", "bsky.social")
        assertTrue(result.overall)
    }

    @Test
    fun `leading or trailing hyphen fails`() {
        val leading = validateServiceHandle("-alice", "bsky.social")
        assertFalse(leading.overall)
        assertFalse(leading.hyphenStartOrEnd)

        val trailing = validateServiceHandle("alice-", "bsky.social")
        assertFalse(trailing.overall)
        assertFalse(trailing.hyphenStartOrEnd)
    }

    @Test
    fun `invalid characters fail`() {
        val space = validateServiceHandle("alice bob", "bsky.social")
        assertFalse(space.overall)
        assertFalse(space.handleChars)

        val special = validateServiceHandle("alice@bob", "bsky.social")
        assertFalse(special.overall)
        assertFalse(special.handleChars)
    }

    @Test
    fun `handle exceeding max length fails`() {
        val longSub = "a".repeat(250)
        val result = validateServiceHandle(longSub, "bsky.social")
        assertFalse(result.overall)
        assertFalse(result.totalLength)
    }
}
