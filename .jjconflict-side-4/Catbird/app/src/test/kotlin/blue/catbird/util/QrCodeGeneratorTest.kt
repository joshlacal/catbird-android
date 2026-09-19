package blue.catbird.util

import org.junit.Assert.assertEquals
import org.junit.Test

class QrCodeGeneratorTest {

    @Test
    fun `starterPackShareUrl formats canonical link`() {
        val url = starterPackShareUrl("alice.bsky.social", "3kxyz")
        assertEquals("https://bsky.app/starter-pack/alice.bsky.social/3kxyz", url)
    }
}
