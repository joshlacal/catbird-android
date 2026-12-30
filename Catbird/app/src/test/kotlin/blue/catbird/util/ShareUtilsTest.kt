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

    @Test
    fun `feedShareUrl builds canonical URL with handle or DID fallback`() {
        val withHandle =
            ShareUtils.feedShareUrl(
                creatorHandle = "alice.bsky.social",
                creatorDid = "did:plc:123",
                feedUri = "at://did:plc:123/app.bsky.feed.generator/whats-hot",
            )
        assertEquals("https://bsky.app/profile/alice.bsky.social/feed/whats-hot", withHandle)

        val withInvalidHandle =
            ShareUtils.feedShareUrl(
                creatorHandle = "handle.invalid",
                creatorDid = "did:plc:123",
                feedUri = "at://did:plc:123/app.bsky.feed.generator/whats-hot",
            )
        assertEquals("https://bsky.app/profile/did:plc:123/feed/whats-hot", withInvalidHandle)
    }

    @Test
    fun `listShareUrl builds canonical URL from creator and list URI`() {
        val url =
            ShareUtils.listShareUrl(
                creatorHandleOrDid = "did:plc:123",
                listUri = "at://did:plc:123/app.bsky.graph.list/3klist",
            )
        assertEquals("https://bsky.app/profile/did:plc:123/lists/3klist", url)
    }
}
