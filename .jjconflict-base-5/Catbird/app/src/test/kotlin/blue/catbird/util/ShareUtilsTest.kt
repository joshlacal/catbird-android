package blue.catbird.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ShareUtilsTest {

    @Test
    fun `profileShareUrl uses handle when valid`() {
        val url = ShareUtils.profileShareUrl(handle = "alice.bsky.social", did = "did:plc:123")
        assertEquals("https://bsky.app/profile/alice.bsky.social", url)
    }

    @Test
    fun `profileShareUrl uses DID when handle is invalid`() {
        val url = ShareUtils.profileShareUrl(handle = "handle.invalid", did = "did:plc:123")
        assertEquals("https://bsky.app/profile/did:plc:123", url)
    }

    @Test
    fun `profileShareUrl uses DID when handle is empty`() {
        val url = ShareUtils.profileShareUrl(handle = "", did = "did:plc:123")
        assertEquals("https://bsky.app/profile/did:plc:123", url)
    }
}
