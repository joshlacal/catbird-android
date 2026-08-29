package blue.catbird.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class KnownFollowersTextTest {

    @Test
    fun `two names with server count greater than two`() {
        val result = knownFollowersText(listOf("Alice", "Bob"), serverCount = 5)
        assertEquals("Followed by Alice, Bob, and 3 others", result)
    }

    @Test
    fun `two names with server count of three`() {
        val result = knownFollowersText(listOf("Alice", "Bob"), serverCount = 3)
        assertEquals("Followed by Alice, Bob, and 1 other", result)
    }

    @Test
    fun `two names with server count of two`() {
        val result = knownFollowersText(listOf("Alice", "Bob"), serverCount = 2)
        assertEquals("Followed by Alice and Bob", result)
    }

    @Test
    fun `one name with server count of two`() {
        val result = knownFollowersText(listOf("Alice"), serverCount = 2)
        assertEquals("Followed by Alice and 1 other", result)
    }

    @Test
    fun `one name with server count of three`() {
        val result = knownFollowersText(listOf("Alice"), serverCount = 3)
        assertEquals("Followed by Alice and 2 others", result)
    }

    @Test
    fun `one name with server count of one`() {
        val result = knownFollowersText(listOf("Alice"), serverCount = 1)
        assertEquals("Followed by Alice", result)
    }

    @Test
    fun `empty names list returns empty string`() {
        val result = knownFollowersText(emptyList(), serverCount = 0)
        assertEquals("", result)
    }
}
