package blue.catbird.util.embed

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
}
