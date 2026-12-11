package blue.catbird.feature.profile.invite

import blue.catbird.util.QrCodeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InviteCodeTest {
    @Test
    fun acceptsProfileIdentitiesFromSupportedLinks() {
        assertEquals("alice.example.com", scannedProfile("  www.bsky.app/profile/@alice.example.com  "))
        assertEquals("alice.example.com", scannedProfile("http://bsky.app/profile/alice.example.com"))
        assertEquals("did:plc:abc", scannedProfile("https://bsky.app/profile/did:plc:abc"))
    }

    @Test
    fun rejectsOtherOriginsAndResources() {
        listOf(
            null,
            "",
            "https://elsewhere.org/profile/alice.example.com",
            "https://bsky.app.example.com/profile/alice.example.com",
            "https://bsky.app/profile/",
            "https://bsky.app/profile/alice.example.com/post/abc",
            "https://bsky.app/notifications",
            "ftp://bsky.app/profile/alice.example.com",
            "https://bsky.app/profile/invalid handle",
        ).forEach { assertNull(it, scannedProfile(it)) }
    }

    @Test
    fun appGeneratedQrDecodesToTheSharedLinkIdentity() {
        val identity = InviteIdentity("did:plc:account", "@alice.example.com")
        assertEquals("https://bsky.app/profile/alice.example.com", identity.url)
        assertEquals("alice.example.com", readQrProfile(QrCodeGenerator.generate(identity.url, sizePx = 256)))
        assertEquals("https://bsky.app/profile/did:plc:account", identity.copy(handle = "handle.invalid").url)
    }
}
