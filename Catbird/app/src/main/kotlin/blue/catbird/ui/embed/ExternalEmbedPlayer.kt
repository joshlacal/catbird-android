package blue.catbird.ui.embed

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import blue.catbird.data.settings.ExternalEmbedPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.util.embed.EmbedPlayerParams
import blue.catbird.util.embed.EmbedPlayerParser
import blue.catbird.util.embed.EmbedPlayerSource
import blue.catbird.util.embed.PlayerSize
import coil3.compose.AsyncImage

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ExternalEmbedPlayer(
    params: EmbedPlayerParams,
    thumb: String?,
    settings: SettingsRepository,
    modifier: Modifier = Modifier,
) {
    val config = LocalConfiguration.current
    var isPlaying by remember { mutableStateOf(false) }
    var showConsentDialog by remember { mutableStateOf(false) }
    var isPageLoading by remember { mutableStateOf(true) }

    val playerSize = remember(params.type, thumb, config.screenHeightDp, config.screenWidthDp) {
        EmbedPlayerParser.playerSize(
            type = params.type,
            hasThumb = !thumb.isNullOrBlank(),
            screenHeightDp = config.screenHeightDp,
            widthDp = config.screenWidthDp,
        )
    }

    val sizeModifier = when (playerSize) {
        is PlayerSize.Aspect -> Modifier.aspectRatio(playerSize.ratio)
        is PlayerSize.FixedHeight -> Modifier.height(playerSize.dp.dp)
    }

    val shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(sizeModifier)
            .clip(shape)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        if (!isPlaying) {
            // Thumbnail with play button overlay
            if (!thumb.isNullOrBlank()) {
                AsyncImage(
                    model = thumb,
                    contentDescription = "Media thumbnail",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.3f)),
                )
            }

            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable {
                        val pref = settings.getExternalEmbedPref(params.source.key)
                        if (pref == ExternalEmbedPref.UNSET) {
                            showConsentDialog = true
                        } else if (pref == ExternalEmbedPref.SHOW) {
                            isPlaying = true
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play media",
                    tint = Color.White,
                    modifier = Modifier.size(32.dp),
                )
            }
        } else {
            // Mounted WebView player
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        this.settings.javaScriptEnabled = true
                        this.settings.mediaPlaybackRequiresUserGesture = false
                        this.settings.setSupportMultipleWindows(false)
                        this.settings.domStorageEnabled = true
                        this.settings.allowFileAccess = false
                        this.settings.allowContentAccess = false
                        this.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        this.keepScreenOn = true

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                return !EmbedWebViewPolicy.shouldAllowNavigation(request.url, params)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isPageLoading = false
                            }
                        }
                        if (EmbedWebViewPolicy.isAllowedPlayerUri(params.playerUri, params.source)) {
                            loadUrl(params.playerUri)
                        } else {
                            isPageLoading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { webView ->
                    webView.loadUrl("about:blank")
                    webView.destroy()
                },
            )

            if (isPageLoading) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier
                        .size(36.dp)
                        .align(Alignment.Center),
                )
            }
        }
    }

    if (showConsentDialog) {
        EmbedConsentDialog(
            source = params.source,
            onEnableAll = {
                val allSources = EmbedPlayerSource.entries.map { it.key }
                settings.setAllExternalEmbedPrefs(allSources, ExternalEmbedPref.SHOW)
                showConsentDialog = false
                isPlaying = true
            },
            onEnableSource = {
                settings.setExternalEmbedPref(params.source.key, ExternalEmbedPref.SHOW)
                showConsentDialog = false
                isPlaying = true
            },
            onHide = {
                settings.setExternalEmbedPref(params.source.key, ExternalEmbedPref.HIDE)
                showConsentDialog = false
            },
            onDismiss = {
                showConsentDialog = false
            },
        )
    }
}

internal object EmbedWebViewPolicy {
    private val STRICT_DNS_HOST_REGEX =
        Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")

    private fun extractValidatedHttpsHost(uri: Uri): String? {
        val rawUrl = uri.toString()
        if (rawUrl.isEmpty() || rawUrl != rawUrl.trim() || rawUrl.any { it.isISOControl() }) {
            return null
        }
        val rawScheme = uri.scheme?.takeIf { it.isNotEmpty() } ?: return null
        if (rawScheme.lowercase(Locale.ROOT) != "https") return null
        if (!rawUrl.startsWith("$rawScheme://")) return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        val rawAuthority = rawUrl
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
        if (uri.port != -1 && uri.port != 443) return null
        return uri.host?.lowercase(Locale.ROOT)
            ?.takeIf { it.length <= 253 && STRICT_DNS_HOST_REGEX.matches(it) }
    }

    fun isAllowedPlayerUri(playerUri: String, source: EmbedPlayerSource): Boolean {
        if (playerUri.isEmpty() || playerUri != playerUri.trim() || playerUri.any { it.isISOControl() }) {
            return false
        }
        val uri = runCatching { playerUri.toUri() }.getOrNull() ?: return false
        val host = extractValidatedHttpsHost(uri) ?: return false
        return isAllowedHostForSource(host, source)
    }

    fun shouldAllowNavigation(requestUri: Uri?, params: EmbedPlayerParams): Boolean {
        if (requestUri == null) return false
        if (!isAllowedPlayerUri(params.playerUri, params.source)) return false
        val host = extractValidatedHttpsHost(requestUri) ?: return false

        if (requestUri.toString() == params.playerUri) {
            return true
        }
        if (params.source == EmbedPlayerSource.YOUTUBE || params.source == EmbedPlayerSource.YOUTUBE_SHORTS) {
            return isYoutubeHost(host)
        }
        return false
    }

    internal fun isYoutubeHost(host: String): Boolean {
        val lower = host.lowercase(Locale.ROOT)
        return lower == "youtube.com" ||
            lower.endsWith(".youtube.com") ||
            lower == "youtube-nocookie.com" ||
            lower.endsWith(".youtube-nocookie.com")
    }

    private fun isAllowedHostForSource(host: String, source: EmbedPlayerSource): Boolean = when (source) {
        EmbedPlayerSource.YOUTUBE,
        EmbedPlayerSource.YOUTUBE_SHORTS -> host == "bsky.app" || isYoutubeHost(host)
        EmbedPlayerSource.TWITCH -> host == "player.twitch.tv" || host == "clips.twitch.tv"
        EmbedPlayerSource.SPOTIFY -> host == "open.spotify.com"
        EmbedPlayerSource.SOUNDCLOUD -> host == "w.soundcloud.com"
        EmbedPlayerSource.APPLE_MUSIC -> host == "embed.music.apple.com"
        EmbedPlayerSource.VIMEO -> host == "player.vimeo.com"
        EmbedPlayerSource.GIPHY -> host == "i.giphy.com"
        EmbedPlayerSource.TENOR,
        EmbedPlayerSource.KLIPY -> host == "t.gifs.bsky.app"
        EmbedPlayerSource.FLICKR -> host == "embedr.flickr.com"
        EmbedPlayerSource.BANDCAMP -> host == "bandcamp.com" || host.endsWith(".bandcamp.com")
    }
}
