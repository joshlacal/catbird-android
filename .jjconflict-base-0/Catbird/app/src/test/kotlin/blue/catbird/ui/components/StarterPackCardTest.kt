package blue.catbird.ui.components

import blue.catbird.domain.model.StarterPackItem
import org.junit.Assert.assertEquals
import org.junit.Test

class StarterPackCardTest {

    @Test
    fun `starter pack item data holds expected values`() {
        val pack = StarterPackItem(
            uri = "at://did:plc:123/app.bsky.graph.starterpack/abc",
            cid = "cid123",
            name = "Tech Starter Pack",
            description = "A great collection of tech accounts",
            creatorHandle = "alice.bsky.social",
            creatorDisplayName = "Alice",
            sampleAvatarUrls = listOf("https://example.com/1.jpg", "https://example.com/2.jpg"),
            joinedCount = 42,
        )

        assertEquals("Tech Starter Pack", pack.name)
        assertEquals("alice.bsky.social", pack.creatorHandle)
        assertEquals(42, pack.joinedCount)
        assertEquals(2, pack.sampleAvatarUrls.size)
    }
}
