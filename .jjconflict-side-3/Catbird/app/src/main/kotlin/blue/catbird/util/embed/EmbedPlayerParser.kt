package blue.catbird.util.embed

import android.net.Uri

enum class EmbedPlayerSource(val label: String) {
    YOUTUBE("YouTube"),
    YOUTUBE_SHORTS("YouTube Shorts"),
    TWITCH("Twitch"),
    SPOTIFY("Spotify"),
    SOUNDCLOUD("SoundCloud"),
    APPLE_MUSIC("Apple Music"),
    VIMEO("Vimeo"),
    GIPHY("GIPHY"),
    TENOR("Tenor"),
    KLIPY("KLIPY"),
    FLICKR("Flickr"),
    BANDCAMP("Bandcamp");

    val key: String get() = name.lowercase()
}

data class EmbedPlayerParams(
    val type: String,
    val playerUri: String,
    val source: EmbedPlayerSource,
    val isGif: Boolean = false,
    val hideDetails: Boolean = false,
    val dimensions: Pair<Int, Int>? = null,
)

sealed class PlayerSize {
    data class Aspect(val ratio: Float) : PlayerSize()
    data class FixedHeight(val dp: Int) : PlayerSize()
}

object EmbedPlayerParser {
    val consentExemptSources: Set<EmbedPlayerSource> = setOf(
        EmbedPlayerSource.TENOR,
        EmbedPlayerSource.KLIPY,
    )

    fun parse(url: String): EmbedPlayerParams? {
        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return null
        }
        val host = uri.host?.lowercase() ?: return null

        // 1. Tenor GIF fast-path
        if (host == "media.tenor.com") {
            val path = uri.path ?: ""
            val segments = uri.pathSegments
            if (segments.size >= 2) {
                val idSegment = segments[0]
                val filename = segments[1]
                if (idSegment.contains("AAAAC")) {
                    val hh = uri.getQueryParameter("hh")?.toIntOrNull()
                    val ww = uri.getQueryParameter("ww")?.toIntOrNull()
                    if (hh != null && ww != null) {
                        val newId = idSegment.replace("AAAAC", "AAAAM")
                        val playerUri = "https://t.gifs.bsky.app/$newId/$filename"
                        return EmbedPlayerParams(
                            type = "tenor_gif",
                            playerUri = playerUri,
                            source = EmbedPlayerSource.TENOR,
                            isGif = true,
                            hideDetails = true,
                            dimensions = ww to hh,
                        )
                    }
                }
            }
            return null
        }

        // 2. Klipy GIF fast-path
        if (host == "static.klipy.com" || host.endsWith(".klipy.com")) {
            val hh = uri.getQueryParameter("hh")?.toIntOrNull()
            val ww = uri.getQueryParameter("ww")?.toIntOrNull()
            if (hh != null && ww != null) {
                val path = uri.path?.removePrefix("/") ?: ""
                val playerUri = "https://t.gifs.bsky.app/$path"
                return EmbedPlayerParams(
                    type = "klipy_gif",
                    playerUri = playerUri,
                    source = EmbedPlayerSource.KLIPY,
                    isGif = true,
                    hideDetails = true,
                    dimensions = ww to hh,
                )
            }
            return null
        }

        // 3. YouTube & YouTube Shorts
        if (host == "youtu.be") {
            val id = uri.pathSegments.firstOrNull()
            if (!id.isNullOrBlank()) {
                val seek = parseTime(uri.getQueryParameter("t") ?: uri.getQueryParameter("start"))
                val startParam = if (seek != null) "&start=$seek" else ""
                return EmbedPlayerParams(
                    type = "youtube_video",
                    playerUri = "https://bsky.app/iframe/youtube.html?videoId=$id$startParam",
                    source = EmbedPlayerSource.YOUTUBE,
                )
            }
        }

        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            val path = uri.path ?: ""
            if (path.startsWith("/shorts/")) {
                val id = uri.pathSegments.getOrNull(1)
                if (!id.isNullOrBlank()) {
                    return EmbedPlayerParams(
                        type = "youtube_short",
                        playerUri = "https://bsky.app/iframe/youtube.html?videoId=$id",
                        source = EmbedPlayerSource.YOUTUBE_SHORTS,
                        hideDetails = true,
                    )
                }
            } else if (path == "/watch") {
                val id = uri.getQueryParameter("v")
                if (!id.isNullOrBlank()) {
                    val seek = parseTime(uri.getQueryParameter("t") ?: uri.getQueryParameter("start"))
                    val startParam = if (seek != null) "&start=$seek" else ""
                    return EmbedPlayerParams(
                        type = "youtube_video",
                        playerUri = "https://bsky.app/iframe/youtube.html?videoId=$id$startParam",
                        source = EmbedPlayerSource.YOUTUBE,
                    )
                }
            } else if (path.startsWith("/embed/") || path.startsWith("/live/")) {
                val id = uri.pathSegments.getOrNull(1)
                if (!id.isNullOrBlank()) {
                    val seek = parseTime(uri.getQueryParameter("t") ?: uri.getQueryParameter("start"))
                    val startParam = if (seek != null) "&start=$seek" else ""
                    return EmbedPlayerParams(
                        type = "youtube_video",
                        playerUri = "https://bsky.app/iframe/youtube.html?videoId=$id$startParam",
                        source = EmbedPlayerSource.YOUTUBE,
                    )
                }
            }
        }

        // 4. Twitch
        if (host == "twitch.tv" || host.endsWith(".twitch.tv") || host == "clips.twitch.tv") {
            if (host == "clips.twitch.tv") {
                val clipId = uri.pathSegments.firstOrNull()
                if (!clipId.isNullOrBlank()) {
                    return EmbedPlayerParams(
                        type = "twitch_clip",
                        playerUri = "https://clips.twitch.tv/embed?clip=$clipId&parent=bsky.app&autoplay=true",
                        source = EmbedPlayerSource.TWITCH,
                    )
                }
            } else {
                val segments = uri.pathSegments
                if (segments.size >= 2 && segments[0] == "videos") {
                    val videoId = segments[1]
                    return EmbedPlayerParams(
                        type = "twitch_video",
                        playerUri = "https://player.twitch.tv/?video=$videoId&parent=bsky.app&autoplay=true",
                        source = EmbedPlayerSource.TWITCH,
                    )
                } else if (segments.size >= 3 && segments[1] == "clip") {
                    val clipId = segments[2]
                    return EmbedPlayerParams(
                        type = "twitch_clip",
                        playerUri = "https://clips.twitch.tv/embed?clip=$clipId&parent=bsky.app&autoplay=true",
                        source = EmbedPlayerSource.TWITCH,
                    )
                } else if (segments.isNotEmpty()) {
                    val channel = segments[0]
                    return EmbedPlayerParams(
                        type = "twitch_stream",
                        playerUri = "https://player.twitch.tv/?channel=$channel&parent=bsky.app&autoplay=true",
                        source = EmbedPlayerSource.TWITCH,
                    )
                }
            }
        }

        // 5. Spotify
        if (host == "open.spotify.com") {
            val segments = uri.pathSegments
            val typeIdx = segments.indexOfFirst { it in listOf("track", "album", "playlist", "episode", "show") }
            if (typeIdx != -1 && typeIdx + 1 < segments.size) {
                val rawType = segments[typeIdx]
                val id = segments[typeIdx + 1]
                val typeStr = if (rawType == "track") "spotify_song" else "spotify_$rawType"
                return EmbedPlayerParams(
                    type = typeStr,
                    playerUri = "https://open.spotify.com/embed/$rawType/$id",
                    source = EmbedPlayerSource.SPOTIFY,
                )
            }
        }

        // 6. SoundCloud
        if (host == "soundcloud.com" || host.endsWith(".soundcloud.com")) {
            val path = uri.path ?: ""
            if (path.isNotBlank() && path != "/") {
                val isSet = path.contains("/sets/")
                val encodedUrl = Uri.encode(url)
                return EmbedPlayerParams(
                    type = if (isSet) "soundcloud_set" else "soundcloud_track",
                    playerUri = "https://w.soundcloud.com/player/?url=$encodedUrl&auto_play=true&visual=false&hide_related=true",
                    source = EmbedPlayerSource.SOUNDCLOUD,
                )
            }
        }

        // 7. Apple Music
        if (host == "music.apple.com") {
            val segments = uri.pathSegments
            if (segments.size >= 3) {
                val country = segments[0]
                val rawType = segments[1]
                if (rawType in listOf("album", "playlist", "song", "post")) {
                    val typeStr = if (rawType == "song") "apple_music_song" else "apple_music_$rawType"
                    val embedUrl = url.replace("music.apple.com", "embed.music.apple.com")
                    return EmbedPlayerParams(
                        type = typeStr,
                        playerUri = embedUrl,
                        source = EmbedPlayerSource.APPLE_MUSIC,
                    )
                }
            }
        }

        // 8. Vimeo
        if (host == "vimeo.com") {
            val id = uri.pathSegments.firstOrNull { it.all { c -> c.isDigit() } }
            if (!id.isNullOrBlank()) {
                return EmbedPlayerParams(
                    type = "vimeo_video",
                    playerUri = "https://player.vimeo.com/video/$id?autoplay=1",
                    source = EmbedPlayerSource.VIMEO,
                )
            }
        }

        // 9. Giphy
        if (host == "giphy.com" || host.endsWith(".giphy.com")) {
            val segments = uri.pathSegments
            val gifId = if (segments.contains("gifs")) {
                val last = segments.lastOrNull()
                last?.substringAfterLast("-") ?: last
            } else if (segments.contains("media")) {
                val mediaIdx = segments.indexOf("media")
                segments.getOrNull(mediaIdx + 1)
            } else {
                segments.lastOrNull()?.substringAfterLast("-")
            }
            if (!gifId.isNullOrBlank()) {
                val cleanId = gifId.substringBefore(".")
                return EmbedPlayerParams(
                    type = "giphy_gif",
                    playerUri = "https://i.giphy.com/media/$cleanId/200.webp",
                    source = EmbedPlayerSource.GIPHY,
                    isGif = true,
                )
            }
        }

        // 10. Flickr
        if (host == "flickr.com" || host.endsWith(".flickr.com")) {
            val segments = uri.pathSegments
            val photosIdx = segments.indexOf("photos")
            if (photosIdx != -1 && photosIdx + 2 < segments.size) {
                val user = segments[photosIdx + 1]
                val id = segments[photosIdx + 2]
                return EmbedPlayerParams(
                    type = "flickr_album",
                    playerUri = "https://embedr.flickr.com/photos/$user/$id",
                    source = EmbedPlayerSource.FLICKR,
                )
            }
        }

        // 11. Bandcamp
        if (host == "bandcamp.com" || host.endsWith(".bandcamp.com")) {
            val path = uri.path ?: ""
            if (path.contains("EmbeddedPlayer")) {
                return EmbedPlayerParams(
                    type = "bandcamp_album",
                    playerUri = url,
                    source = EmbedPlayerSource.BANDCAMP,
                )
            }
        }

        return null
    }

    fun playerSize(type: String, hasThumb: Boolean, screenHeightDp: Int, widthDp: Int): PlayerSize {
        return when {
            type == "youtube_short" -> {
                val factor = if (screenHeightDp < 600) 1.75f else 1.5f
                PlayerSize.Aspect((9f / 16f) * factor)
            }
            type in listOf("spotify_album", "spotify_playlist", "apple_music_album", "apple_music_playlist", "soundcloud_set") -> {
                PlayerSize.FixedHeight(380)
            }
            type in listOf("spotify_song", "spotify_track") -> {
                PlayerSize.FixedHeight(if (widthDp <= 300) 155 else 232)
            }
            type == "soundcloud_track" -> {
                PlayerSize.FixedHeight(165)
            }
            type == "apple_music_song" -> {
                PlayerSize.FixedHeight(150)
            }
            type in listOf("bandcamp_album", "bandcamp_track") -> {
                PlayerSize.Aspect(1f)
            }
            else -> {
                PlayerSize.Aspect(16f / 9f)
            }
        }
    }

    private fun parseTime(timeStr: String?): Int? {
        if (timeStr.isNullOrBlank()) return null
        timeStr.toIntOrNull()?.let { return it }
        val clean = timeStr.trim().lowercase()
        var total = 0
        var current = 0
        for (char in clean) {
            when (char) {
                in '0'..'9' -> current = current * 10 + (char - '0')
                'h' -> { total += current * 3600; current = 0 }
                'm' -> { total += current * 60; current = 0 }
                's' -> { total += current; current = 0 }
            }
        }
        total += current
        return if (total > 0) total else null
    }
}
