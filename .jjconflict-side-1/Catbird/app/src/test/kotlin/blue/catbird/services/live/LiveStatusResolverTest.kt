package blue.catbird.services.live

import blue.catbird.domain.model.LiveExternal
import blue.catbird.domain.model.LiveStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class LiveStatusResolverTest {

    private val fixedInstant = Instant.parse("2026-08-24T12:00:00Z")
    private val clock = Clock.fixed(fixedInstant, ZoneId.of("UTC"))
    private val resolver = LiveStatusResolver(clock)

    @Test
    fun `allowed domain with future expiry resolves to active live status`() {
        val status = LiveStatus(
            uri = "at://did:plc:streamer/app.bsky.actor.status/self",
            cid = "cid123",
            expiresAt = fixedInstant.plusSeconds(3600),
            isDisabled = false,
            external = LiveExternal(
                uri = "https://twitch.tv/streamer",
                title = "Gaming Stream",
                description = "Come hang out",
                thumbUrl = "https://example.com/thumb.jpg"
            )
        )

        val result = resolver.resolve("did:plc:streamer", status, null)
        assertTrue(result.isActive)
        assertNotNull(result.status)
        assertEquals("https://twitch.tv/streamer", result.status?.external?.uri)
    }

    @Test
    fun `disallowed domain resolves to NOT_LIVE`() {
        val status = LiveStatus(
            uri = "at://did:plc:streamer/app.bsky.actor.status/self",
            cid = "cid123",
            expiresAt = fixedInstant.plusSeconds(3600),
            isDisabled = false,
            external = LiveExternal(
                uri = "https://untrusted-video-host.com/live",
                title = "Stream",
                description = "Watch",
                thumbUrl = null
            )
        )

        val result = resolver.resolve("did:plc:streamer", status, null)
        assertFalse(result.isActive)
        assertEquals(null, result.status)
    }

    @Test
    fun `expired status resolves to inactive status`() {
        val status = LiveStatus(
            uri = "at://did:plc:streamer/app.bsky.actor.status/self",
            cid = "cid123",
            expiresAt = fixedInstant.minusSeconds(10), // expired
            isDisabled = false,
            external = LiveExternal(
                uri = "https://youtube.com/live/abc",
                title = "Stream",
                description = "Watch",
                thumbUrl = null
            )
        )

        val result = resolver.resolve("did:plc:streamer", status, null)
        assertFalse(result.isActive)
        assertNotNull(result.status)
    }

    @Test
    fun `disabled status resolves to inactive status`() {
        val status = LiveStatus(
            uri = "at://did:plc:streamer/app.bsky.actor.status/self",
            cid = "cid123",
            expiresAt = fixedInstant.plusSeconds(3600),
            isDisabled = true,
            external = LiveExternal(
                uri = "https://youtube.com/live/abc",
                title = "Stream",
                description = "Watch",
                thumbUrl = null
            )
        )

        val result = resolver.resolve("did:plc:streamer", status, null)
        assertFalse(result.isActive)
        assertNotNull(result.status)
    }

    @Test
    fun `null status resolves to NOT_LIVE`() {
        val result = resolver.resolve("did:plc:streamer", null, null)
        assertFalse(result.isActive)
        assertEquals(null, result.status)
    }

    @Test
    fun `apexDomain extracts registrable domain correctly`() {
        assertEquals("twitch.tv", LiveStatusResolver.apexDomain("twitch.tv"))
        assertEquals("twitch.tv", LiveStatusResolver.apexDomain("www.twitch.tv"))
        assertEquals("twitch.tv", LiveStatusResolver.apexDomain("player.twitch.tv"))
        assertEquals("youtube.com", LiveStatusResolver.apexDomain("m.youtube.com"))
        assertEquals("nba.smart.link", LiveStatusResolver.apexDomain("nba.smart.link"))
    }
}
