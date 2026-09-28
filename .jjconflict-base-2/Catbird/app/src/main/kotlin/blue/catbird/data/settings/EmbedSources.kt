package blue.catbird.data.settings

import java.net.URI

enum class EmbedSource(val label: String, val hostPatterns: List<String>) {
    YOUTUBE("YouTube", listOf("youtube.com", "youtu.be")),
    VIMEO("Vimeo", listOf("vimeo.com")),
    TWITCH("Twitch", listOf("twitch.tv")),
    GIPHY("GIPHY", listOf("giphy.com")),
    TENOR("Tenor", listOf("tenor.com")),
    SPOTIFY("Spotify", listOf("open.spotify.com", "spotify.com")),
    APPLE_MUSIC("Apple Music", listOf("music.apple.com")),
    SOUNDCLOUD("SoundCloud", listOf("soundcloud.com")),
    FLICKR("Flickr", listOf("flickr.com", "flic.kr")),
    BANDCAMP("Bandcamp", listOf("bandcamp.com"));

    companion object {
        val EXEMPT_SOURCES: Set<EmbedSource> = setOf(GIPHY, TENOR)
    }
}

fun embedSourceForUrl(url: String): EmbedSource? {
    val host = runCatching {
        val parsed = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        URI(parsed).host?.lowercase()
    }.getOrNull() ?: return null

    return EmbedSource.entries.find { source ->
        source.hostPatterns.any { pattern ->
            host == pattern || host.endsWith(".$pattern")
        }
    }
}
