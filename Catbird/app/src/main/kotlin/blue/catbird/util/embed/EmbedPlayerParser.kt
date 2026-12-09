package blue.catbird.util.embed

import android.net.Uri
import java.util.Locale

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

    val key: String get() = name.lowercase(Locale.ROOT)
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

    private val STRICT_DNS_HOST_REGEX =
        Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")

    fun parse(url: String): EmbedPlayerParams? {
        if (url.isEmpty() || url != url.trim() || url.any { it.isISOControl() }) {
            return null
        }
        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return null
        }
        val rawScheme = uri.scheme?.takeIf { it.isNotEmpty() } ?: return null
        if (rawScheme.lowercase(Locale.ROOT) != "https") {
            return null
        }
        if (!url.startsWith("$rawScheme://")) {
            return null
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return null
        }
        val rawAuthority = url
            .substring(rawScheme.length + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        val encodedAuthority = uri.encodedAuthority
        if (rawAuthority.isEmpty() ||
            encodedAuthority.isNullOrBlank() ||
            rawAuthority != encodedAuthority ||
            rawAuthority.contains('%') ||
            rawAuthority.contains('\\') ||
            rawAuthority.contains('@')
        ) {
            return null
        }
        if (uri.port != -1 && uri.port != 443) {
            return null
        }
        val host = uri.host?.lowercase(Locale.ROOT)
            ?.takeIf { it.length <= 253 && STRICT_DNS_HOST_REGEX.matches(it) }
            ?: return null

        // 1. Tenor GIF fast-path
        if (host == "media.tenor.com") {
            val segments = uri.pathSegments
            if (segments.size >= 2) {
                val idSegment = segments[0]
                val filename = segments[1]
                if (isSafePathSegment(idSegment) && isSafePathSegment(filename) && idSegment.contains("AAAAC")) {
                    val hh = uri.getQueryParameter("hh")?.toIntOrNull()
                    val ww = uri.getQueryParameter("ww")?.toIntOrNull()
                    if (hh != null && ww != null) {
                        val newId = idSegment.replace("AAAAC", "AAAAM")
                        val playerUri = Uri.Builder()
                            .scheme("https")
                            .authority("t.gifs.bsky.app")
                            .appendPath(newId)
                            .appendPath(filename)
                            .build()
                            .toString()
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
            val segments = uri.pathSegments
            if (hh != null && ww != null && segments.isNotEmpty() && segments.all(::isSafePathSegment)) {
                val builder = Uri.Builder()
                    .scheme("https")
                    .authority("t.gifs.bsky.app")
                segments.forEach { builder.appendPath(it) }
                return EmbedPlayerParams(
                    type = "klipy_gif",
                    playerUri = builder.build().toString(),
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
            val id = uri.pathSegments.firstOrNull()?.takeIf(::isSafePathSegment)
            if (id != null) {
                val seek = parseTime(uri.getQueryParameter("t") ?: uri.getQueryParameter("start"))
                return EmbedPlayerParams(
                    type = "youtube_video",
                    playerUri = buildYoutubePlayerUri(id, seek),
                    source = EmbedPlayerSource.YOUTUBE,
                )
            }
        }

        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            val path = uri.path ?: ""
            if (path.startsWith("/shorts/")) {
                val id = uri.pathSegments.getOrNull(1)?.takeIf(::isSafePathSegment)
                if (id != null) {
                    return EmbedPlayerParams(
                        type = "youtube_short",
                        playerUri = buildYoutubePlayerUri(id, null),
                        source = EmbedPlayerSource.YOUTUBE_SHORTS,
                        hideDetails = true,
                    )
                }
            } else if (path == "/watch") {
                val id = uri.getQueryParameter("v")?.takeIf { it.isNotBlank() }
                if (id != null) {
                    val seek = parseTime(uri.getQueryParameter("t") ?: uri.getQueryParameter("start"))
                    return EmbedPlayerParams(
                        type = "youtube_video",
                        playerUri = buildYoutubePlayerUri(id, seek),
                        source = EmbedPlayerSource.YOUTUBE,
                    )
                }
            } else if (path.startsWith("/embed/") || path.startsWith("/live/")) {
                val id = uri.pathSegments.getOrNull(1)?.takeIf(::isSafePathSegment)
                if (id != null) {
                    val seek = parseTime(uri.getQueryParameter("t") ?: uri.getQueryParameter("start"))
                    return EmbedPlayerParams(
                        type = "youtube_video",
                        playerUri = buildYoutubePlayerUri(id, seek),
                        source = EmbedPlayerSource.YOUTUBE,
                    )
                }
            }
        }

        // 4. Twitch
        if (host == "twitch.tv" || host.endsWith(".twitch.tv") || host == "clips.twitch.tv") {
            if (host == "clips.twitch.tv") {
                val clipId = uri.pathSegments.firstOrNull()?.takeIf(::isSafePathSegment)
                if (clipId != null) {
                    val playerUri = Uri.Builder()
                        .scheme("https")
                        .authority("clips.twitch.tv")
                        .appendPath("embed")
                        .appendQueryParameter("clip", clipId)
                        .appendQueryParameter("parent", "bsky.app")
                        .appendQueryParameter("autoplay", "true")
                        .build()
                        .toString()
                    return EmbedPlayerParams(
                        type = "twitch_clip",
                        playerUri = playerUri,
                        source = EmbedPlayerSource.TWITCH,
                    )
                }
            } else {
                val segments = uri.pathSegments
                if (segments.size >= 2 && segments[0] == "videos" && isSafePathSegment(segments[1])) {
                    val videoId = segments[1]
                    val playerUri = Uri.Builder()
                        .scheme("https")
                        .authority("player.twitch.tv")
                        .appendPath("")
                        .appendQueryParameter("video", videoId)
                        .appendQueryParameter("parent", "bsky.app")
                        .appendQueryParameter("autoplay", "true")
                        .build()
                        .toString()
                    return EmbedPlayerParams(
                        type = "twitch_video",
                        playerUri = playerUri,
                        source = EmbedPlayerSource.TWITCH,
                    )
                } else if (segments.size >= 3 && segments[1] == "clip" && isSafePathSegment(segments[2])) {
                    val clipId = segments[2]
                    val playerUri = Uri.Builder()
                        .scheme("https")
                        .authority("clips.twitch.tv")
                        .appendPath("embed")
                        .appendQueryParameter("clip", clipId)
                        .appendQueryParameter("parent", "bsky.app")
                        .appendQueryParameter("autoplay", "true")
                        .build()
                        .toString()
                    return EmbedPlayerParams(
                        type = "twitch_clip",
                        playerUri = playerUri,
                        source = EmbedPlayerSource.TWITCH,
                    )
                } else if (segments.isNotEmpty() && isSafePathSegment(segments[0])) {
                    val channel = segments[0]
                    val playerUri = Uri.Builder()
                        .scheme("https")
                        .authority("player.twitch.tv")
                        .appendPath("")
                        .appendQueryParameter("channel", channel)
                        .appendQueryParameter("parent", "bsky.app")
                        .appendQueryParameter("autoplay", "true")
                        .build()
                        .toString()
                    return EmbedPlayerParams(
                        type = "twitch_stream",
                        playerUri = playerUri,
                        source = EmbedPlayerSource.TWITCH,
                    )
                }
            }
        }

        // 5. Spotify
        if (host == "open.spotify.com") {
            val segments = uri.pathSegments
            val typeIdx = segments.indexOfFirst { it in listOf("track", "album", "playlist", "episode", "show") }
            if (typeIdx != -1 && typeIdx + 1 < segments.size && isSafePathSegment(segments[typeIdx + 1])) {
                val rawType = segments[typeIdx]
                val id = segments[typeIdx + 1]
                val typeStr = if (rawType == "track") "spotify_song" else "spotify_$rawType"
                val playerUri = Uri.Builder()
                    .scheme("https")
                    .authority("open.spotify.com")
                    .appendPath("embed")
                    .appendPath(rawType)
                    .appendPath(id)
                    .build()
                    .toString()
                return EmbedPlayerParams(
                    type = typeStr,
                    playerUri = playerUri,
                    source = EmbedPlayerSource.SPOTIFY,
                )
            }
        }

        // 6. SoundCloud
        if (host == "soundcloud.com" || host.endsWith(".soundcloud.com")) {
            val segments = uri.pathSegments
            if (segments.isNotEmpty() && segments.all(::isSafePathSegment)) {
                val isSet = segments.contains("sets")
                val canonicalTarget = rebuildCanonicalHttpsUrl(host, uri)
                val playerUri = Uri.Builder()
                    .scheme("https")
                    .authority("w.soundcloud.com")
                    .appendPath("player")
                    .appendPath("")
                    .appendQueryParameter("url", canonicalTarget)
                    .appendQueryParameter("auto_play", "true")
                    .appendQueryParameter("visual", "false")
                    .appendQueryParameter("hide_related", "true")
                    .build()
                    .toString()
                return EmbedPlayerParams(
                    type = if (isSet) "soundcloud_set" else "soundcloud_track",
                    playerUri = playerUri,
                    source = EmbedPlayerSource.SOUNDCLOUD,
                )
            }
        }

        // 7. Apple Music
        if (host == "music.apple.com") {
            val segments = uri.pathSegments
            if (segments.size >= 3 && segments.all(::isSafePathSegment)) {
                val rawType = segments[1]
                if (rawType in listOf("album", "playlist", "song", "post")) {
                    val typeStr = if (rawType == "song") "apple_music_song" else "apple_music_$rawType"
                    val embedUrl = rebuildCanonicalHttpsUrl("embed.music.apple.com", uri)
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
            val id = uri.pathSegments.firstOrNull { it.isNotEmpty() && it.all { c -> c.isDigit() } }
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
                if (isSafePathSegment(cleanId)) {
                    val playerUri = Uri.Builder()
                        .scheme("https")
                        .authority("i.giphy.com")
                        .appendPath("media")
                        .appendPath(cleanId)
                        .appendPath("200.webp")
                        .build()
                        .toString()
                    return EmbedPlayerParams(
                        type = "giphy_gif",
                        playerUri = playerUri,
                        source = EmbedPlayerSource.GIPHY,
                        isGif = true,
                    )
                }
            }
        }

        // 10. Flickr
        if (host == "flickr.com" || host.endsWith(".flickr.com")) {
            val segments = uri.pathSegments
            val photosIdx = segments.indexOf("photos")
            if (photosIdx != -1 && photosIdx + 2 < segments.size) {
                val user = segments[photosIdx + 1]
                val id = segments[photosIdx + 2]
                if (isSafePathSegment(user) && isSafePathSegment(id)) {
                    val playerUri = Uri.Builder()
                        .scheme("https")
                        .authority("embedr.flickr.com")
                        .appendPath("photos")
                        .appendPath(user)
                        .appendPath(id)
                        .build()
                        .toString()
                    return EmbedPlayerParams(
                        type = "flickr_album",
                        playerUri = playerUri,
                        source = EmbedPlayerSource.FLICKR,
                    )
                }
            }
        }

        // 11. Bandcamp
        if (host == "bandcamp.com" || host.endsWith(".bandcamp.com")) {
            val segments = uri.pathSegments
            if (segments.isNotEmpty() && segments.all(::isSafePathSegment) && segments.any { it == "EmbeddedPlayer" }) {
                val canonicalUrl = rebuildCanonicalHttpsUrl(host, uri, preserveBandcampEquals = true)
                return EmbedPlayerParams(
                    type = "bandcamp_album",
                    playerUri = canonicalUrl,
                    source = EmbedPlayerSource.BANDCAMP,
                )
            }
        }

        return null
    }

    private fun isSafePathSegment(segment: String): Boolean =
        segment.isNotBlank() && segment != "." && segment != ".." && !segment.contains('/') && !segment.contains('\\')

    private fun buildYoutubePlayerUri(videoId: String, seekSeconds: Int?): String {
        val builder = Uri.Builder()
            .scheme("https")
            .authority("bsky.app")
            .appendPath("iframe")
            .appendPath("youtube.html")
            .appendQueryParameter("videoId", videoId)
        if (seekSeconds != null) {
            builder.appendQueryParameter("start", seekSeconds.toString())
        }
        return builder.build().toString()
    }

    private fun rebuildCanonicalHttpsUrl(
        targetHost: String,
        sourceUri: Uri,
        preserveBandcampEquals: Boolean = false,
    ): String {
        val builder = Uri.Builder()
            .scheme("https")
            .authority(targetHost)
        for (segment in sourceUri.pathSegments) {
            if (preserveBandcampEquals) {
                builder.appendEncodedPath(Uri.encode(segment, "="))
            } else {
                builder.appendPath(segment)
            }
        }
        val queryNames = runCatching { sourceUri.queryParameterNames }.getOrDefault(emptySet())
        for (name in queryNames) {
            val values = runCatching { sourceUri.getQueryParameters(name) }.getOrDefault(emptyList())
            for (value in values) {
                builder.appendQueryParameter(name, value)
            }
        }
        return builder.build().toString()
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
        val clean = timeStr.trim().lowercase(Locale.ROOT)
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
