package blue.catbird.util.embed

import android.net.Uri
import blue.catbird.ui.embed.EmbedWebViewPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EmbedPlayerParserTest {

    @Test
    fun parsesTenorGifWithDims() {
        val p = EmbedPlayerParser.parse("https://media.tenor.com/abcAAAACdef/cat.gif?hh=270&ww=480")
        assertNotNull(p)
        assertEquals(EmbedPlayerSource.TENOR, p!!.source)
        assertTrue(p.isGif)
        assertEquals(480 to 270, p.dimensions)
        assertEquals("https://t.gifs.bsky.app/abcAAAAMdef/cat.gif", p.playerUri)
    }

    @Test
    fun tenorWithoutDims_isRejected() {
        assertNull(EmbedPlayerParser.parse("https://media.tenor.com/abcAAAACdef/cat.gif"))
    }

    @Test
    fun parsesKlipyGifWithDims() {
        val p = EmbedPlayerParser.parse("https://static.klipy.com/gifs/funny-dog.gif?hh=300&ww=400")
        assertNotNull(p)
        assertEquals(EmbedPlayerSource.KLIPY, p!!.source)
        assertTrue(p.isGif)
        assertEquals(400 to 300, p.dimensions)
        assertEquals("https://t.gifs.bsky.app/gifs/funny-dog.gif", p.playerUri)
    }

    @Test
    fun parsesYoutubeWatchUrl() {
        val p = EmbedPlayerParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=43s")
        assertNotNull(p)
        assertEquals("youtube_video", p!!.type)
        assertEquals(EmbedPlayerSource.YOUTUBE, p.source)
        assertTrue(p.playerUri.contains("videoId=dQw4w9WgXcQ"))
        assertTrue(p.playerUri.contains("start=43"))
    }

    @Test
    fun parsesYoutubeShortsUrl() {
        val p = EmbedPlayerParser.parse("https://www.youtube.com/shorts/abcdef12345")
        assertNotNull(p)
        assertEquals("youtube_short", p!!.type)
        assertEquals(EmbedPlayerSource.YOUTUBE_SHORTS, p.source)
        assertTrue(p.hideDetails)
        assertTrue(p.playerUri.contains("videoId=abcdef12345"))
    }

    @Test
    fun parsesYoutuDotBeUrl() {
        val p = EmbedPlayerParser.parse("https://youtu.be/dQw4w9WgXcQ?start=90")
        assertNotNull(p)
        assertEquals("youtube_video", p!!.type)
        assertTrue(p.playerUri.contains("videoId=dQw4w9WgXcQ"))
        assertTrue(p.playerUri.contains("start=90"))
    }

    @Test
    fun parsesSpotifyUrls() {
        val song = EmbedPlayerParser.parse("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT")
        assertNotNull(song)
        assertEquals("spotify_song", song!!.type)
        assertEquals(EmbedPlayerSource.SPOTIFY, song.source)
        assertEquals("https://open.spotify.com/embed/track/4cOdK2wGLETKBW3PvgPWqT", song.playerUri)

        val album = EmbedPlayerParser.parse("https://open.spotify.com/album/1DFixLWuPkv3KT3TnV35m3")
        assertNotNull(album)
        assertEquals("spotify_album", album!!.type)
    }

    @Test
    fun parsesTwitchUrls() {
        val stream = EmbedPlayerParser.parse("https://twitch.tv/ninja")
        assertNotNull(stream)
        assertEquals("twitch_stream", stream!!.type)
        assertEquals(EmbedPlayerSource.TWITCH, stream.source)

        val clip = EmbedPlayerParser.parse("https://clips.twitch.tv/GloriousTameOpossumFailFish")
        assertNotNull(clip)
        assertEquals("twitch_clip", clip!!.type)
    }

    @Test
    fun parsesSoundCloudUrls() {
        val track = EmbedPlayerParser.parse("https://soundcloud.com/artist/song")
        assertNotNull(track)
        assertEquals("soundcloud_track", track!!.type)
        assertEquals(EmbedPlayerSource.SOUNDCLOUD, track.source)

        val set = EmbedPlayerParser.parse("https://soundcloud.com/artist/sets/album")
        assertNotNull(set)
        assertEquals("soundcloud_set", set!!.type)
    }

    @Test
    fun parsesVimeoUrl() {
        val vimeo = EmbedPlayerParser.parse("https://vimeo.com/76979871")
        assertNotNull(vimeo)
        assertEquals("vimeo_video", vimeo!!.type)
        assertEquals(EmbedPlayerSource.VIMEO, vimeo.source)
        assertEquals("https://player.vimeo.com/video/76979871?autoplay=1", vimeo.playerUri)
    }

    @Test
    fun parsesGiphyUrl() {
        val giphy = EmbedPlayerParser.parse("https://giphy.com/gifs/funny-cat-3o7aD2saalBwwftBIY")
        assertNotNull(giphy)
        assertEquals("giphy_gif", giphy!!.type)
        assertEquals(EmbedPlayerSource.GIPHY, giphy.source)
        assertTrue(giphy.isGif)
        assertEquals("https://i.giphy.com/media/3o7aD2saalBwwftBIY/200.webp", giphy.playerUri)
    }

    @Test
    fun parsesPlayerSizes() {
        val shortAspect = EmbedPlayerParser.playerSize("youtube_short", false, 800, 400)
        assertTrue(shortAspect is PlayerSize.Aspect)
        assertEquals((9f / 16f) * 1.5f, (shortAspect as PlayerSize.Aspect).ratio, 0.001f)

        val spotifyAlbumHeight = EmbedPlayerParser.playerSize("spotify_album", false, 800, 400)
        assertEquals(PlayerSize.FixedHeight(380), spotifyAlbumHeight)

        val spotifySongHeight = EmbedPlayerParser.playerSize("spotify_song", false, 800, 400)
        assertEquals(PlayerSize.FixedHeight(232), spotifySongHeight)

        val spotifySmallSongHeight = EmbedPlayerParser.playerSize("spotify_song", false, 800, 280)
        assertEquals(PlayerSize.FixedHeight(155), spotifySmallSongHeight)
    }

    @Test
    fun parsesGifAltText() {
        val userAlt = parseAltFromGifDescription("Alt: Cute orange cat playing")
        assertEquals("Cute orange cat playing", userAlt.alt)
        assertTrue(userAlt.isPreferred)

        val tenorDefault = parseAltFromGifDescription("ALT: funny gif")
        assertEquals("funny gif", tenorDefault.alt)
        assertFalse(tenorDefault.isPreferred)

        val plain = parseAltFromGifDescription("A regular caption")
        assertEquals("A regular caption", plain.alt)
        assertFalse(plain.isPreferred)
    }

    @Test
    fun rejectsNonHttpsSchemesForAllEmbedProviders() {
        val rejectedUrls = listOf(
            "javascript://bandcamp.com/%0aalert(1)/EmbeddedPlayer",
            "http://bandcamp.com/EmbeddedPlayer/album=12345/size=large/",
            "file://bandcamp.com/EmbeddedPlayer/etc/passwd",
            "javascript://music.apple.com/%0aalert(1)/us/album/foo/123",
            "http://music.apple.com/us/album/foo/123",
            "file://music.apple.com/us/album/foo/123",
            "http://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "javascript://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "file://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "http://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT",
            "http://twitch.tv/ninja",
            "http://soundcloud.com/artist/song",
            "http://vimeo.com/76979871",
            "https://user:pass@www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://bandcamp.com:8443/EmbeddedPlayer/album=12345",
            "https://bandcamp.com/EmbeddedPlayer/../../secret",
            "https://evil.com%40artist.bandcamp.com/EmbeddedPlayer/album=1",
            "https://evil.com%40www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://evil.com\\@www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://evil.com\\@artist.bandcamp.com/EmbeddedPlayer/album=1",
            "https://www.youtube.com\\@evil.com/watch?v=dQw4w9WgXcQ",
            "https://artist.bandcamp.com\\@evil.com/EmbeddedPlayer/album=1",
            "https://artist.bandcamp.com%2F.evil.com/EmbeddedPlayer/album=1",
            " https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        )
        for (badUrl in rejectedUrls) {
            assertNull("Expected '$badUrl' to be rejected", EmbedPlayerParser.parse(badUrl))
        }
    }

    @Test
    fun canonicalizesBandcampAppleMusicAndEncodesSegments() {
        val bandcamp = EmbedPlayerParser.parse(
            "HTTPS://artist.bandcamp.com/EmbeddedPlayer/album=12345/size=large/#frag",
        )
        assertNotNull(bandcamp)
        assertEquals(EmbedPlayerSource.BANDCAMP, bandcamp!!.source)
        assertEquals("https://artist.bandcamp.com/EmbeddedPlayer/album=12345/size=large", bandcamp.playerUri)
        assertFalse(bandcamp.playerUri.contains("#frag"))

        val apple = EmbedPlayerParser.parse(
            "HTTPS://music.apple.com/us/album/example/12345?i=67890#ignored",
        )
        assertNotNull(apple)
        assertEquals(EmbedPlayerSource.APPLE_MUSIC, apple!!.source)
        assertEquals("https://embed.music.apple.com/us/album/example/12345?i=67890", apple.playerUri)

        // Query-parameter injection in YouTube video ID must be encoded, not injected as separate query param
        val ytInjected = EmbedPlayerParser.parse("https://www.youtube.com/watch?v=abc%26evil%3D1")
        assertNotNull(ytInjected)
        assertFalse(ytInjected!!.playerUri.contains("&evil=1"))
        assertTrue(ytInjected.playerUri.contains("videoId=abc%26evil%3D1"))
    }

    @Test
    fun webViewPolicyEnforcesHttpsAndStrictHostAllowlist() {
        val ytParams = EmbedPlayerParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ")!!
        assertTrue(EmbedWebViewPolicy.isAllowedPlayerUri(ytParams.playerUri, ytParams.source))
        assertTrue(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse(ytParams.playerUri), ytParams))
        assertTrue(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://youtube.com/embed/dQw4w9WgXcQ"), ytParams))
        assertTrue(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://www.youtube.com/embed/dQw4w9WgXcQ"), ytParams))
        assertTrue(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://m.youtube.com/watch?v=dQw4w9WgXcQ"), ytParams))
        assertTrue(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ"), ytParams))

        // Lookalike suffix hosts, HTTP downgrade, and non-HTTPS schemes MUST be rejected
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://evil-youtube.com/embed/1"), ytParams))
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://notyoutube.com/embed/1"), ytParams))
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("http://www.youtube.com/embed/1"), ytParams))
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("javascript:alert(1)"), ytParams))
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("file:///etc/passwd"), ytParams))
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("https://www.youtube.com:8443/embed/1"), ytParams))

        // Forged non-HTTPS or mismatched-host EmbedPlayerParams MUST be rejected by isAllowedPlayerUri
        val forgedJsParams = EmbedPlayerParams(
            type = "bandcamp_album",
            playerUri = "javascript:alert(1)",
            source = EmbedPlayerSource.BANDCAMP,
        )
        assertFalse(EmbedWebViewPolicy.isAllowedPlayerUri(forgedJsParams.playerUri, forgedJsParams.source))
        assertFalse(EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse("javascript:alert(1)"), forgedJsParams))

        val forgedHostParams = EmbedPlayerParams(
            type = "bandcamp_album",
            playerUri = "https://evil-bandcamp.com/EmbeddedPlayer",
            source = EmbedPlayerSource.BANDCAMP,
        )
        assertFalse(EmbedWebViewPolicy.isAllowedPlayerUri(forgedHostParams.playerUri, forgedHostParams.source))

        // Encoded authority (@ / %40 / \) hostname confusion MUST be rejected by EmbedWebViewPolicy
        val encodedAuthBandcamp = EmbedPlayerParams(
            type = "bandcamp_album",
            playerUri = "https://evil.com%40artist.bandcamp.com/EmbeddedPlayer/album=1",
            source = EmbedPlayerSource.BANDCAMP,
        )
        assertFalse(EmbedWebViewPolicy.isAllowedPlayerUri(encodedAuthBandcamp.playerUri, encodedAuthBandcamp.source))
        assertFalse(
            EmbedWebViewPolicy.shouldAllowNavigation(
                Uri.parse("https://evil.com%40www.youtube.com/embed/1"),
                ytParams,
            ),
        )
        assertFalse(
            EmbedWebViewPolicy.shouldAllowNavigation(
                Uri.parse("https://evil.com\\@www.youtube.com/embed/1"),
                ytParams,
            ),
        )
        assertFalse(
            EmbedWebViewPolicy.shouldAllowNavigation(
                Uri.parse("https://www.youtube.com\\@evil.com/embed/1"),
                ytParams,
            ),
        )
        val backslashBandcamp = EmbedPlayerParams(
            type = "bandcamp_album",
            playerUri = "https://artist.bandcamp.com\\@evil.com/EmbeddedPlayer/album=1",
            source = EmbedPlayerSource.BANDCAMP,
        )
        assertFalse(EmbedWebViewPolicy.isAllowedPlayerUri(backslashBandcamp.playerUri, backslashBandcamp.source))
    }
}
