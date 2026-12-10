package blue.catbird.util

import android.net.Uri
import android.os.Build
import blue.catbird.ui.embed.EmbedWebViewPolicy
import blue.catbird.util.embed.EmbedPlayerParser
import blue.catbird.util.embed.EmbedPlayerSource
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the accept/reject behaviour of the four URL security helpers so that
 * consolidating their shared checks cannot loosen (or silently change) any of them.
 *
 * Every row was recorded against the pre-consolidation implementations. Columns:
 * - [Row.embedParse]: `EmbedPlayerParser.parse(url) != null`
 * - [Row.embedPlayer]: `EmbedWebViewPolicy.isAllowedPlayerUri(url, YOUTUBE)`
 * - [Row.embedNav]: `EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse(url), youtubeParams)`
 * - [Row.browser]: `InAppBrowser.parseAllowedUri(url)?.toString()` (null = rejected)
 * - [Row.warn]: `LinkWarningHelper.linkRequiresWarning(url)` with an empty label
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class UrlSecurityPinningTest {
    private data class Row(
        val url: String,
        val embedParse: Boolean,
        val embedPlayer: Boolean,
        val embedNav: Boolean,
        val browser: String?,
        val warn: Boolean,
    )

    private val yt = "www.youtube.com/watch?v=dQw4w9WgXcQ"
    private val longHost =
        List(4) { "a".repeat(63) }.joinToString(".") + ".youtube.com"

    private val rows =
        listOf(
            // Baseline accepts.
            Row("https://$yt", true, true, true, "https://$yt", false),
            Row("HTTPS://$yt", true, true, true, "https://$yt", false),
            Row("https://WWW.YouTube.com/watch?v=dQw4w9WgXcQ", true, true, true, "https://WWW.YouTube.com/watch?v=dQw4w9WgXcQ", false),
            Row(
                "https://www.youtube.com:443/watch?v=dQw4w9WgXcQ",
                true,
                true,
                true,
                "https://www.youtube.com:443/watch?v=dQw4w9WgXcQ",
                false,
            ),
            // Scheme policy.
            Row("http://$yt", false, false, false, "http://$yt", false),
            Row("HTTP://localhost:2583/xrpc", false, false, false, "http://localhost:2583/xrpc", false),
            Row("javascript:alert(1)", false, false, false, null, true),
            Row("intent://scan/#Intent;scheme=zxing;end", false, false, false, null, true),
            Row("file:///etc/hosts", false, false, false, null, true),
            Row("ftp://www.youtube.com/x", false, false, false, null, true),
            Row("www.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            Row("https:www.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            Row("https:/www.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            // Action schemes.
            Row("mailto:alice@example.com", false, false, false, "mailto:alice@example.com", false),
            Row("MAILTO:alice@example.com", false, false, false, "mailto:alice@example.com", false),
            Row("tel:+15551234567", false, false, false, "tel:+15551234567", false),
            Row("mailto:", false, false, false, null, true),
            Row("tel:%20", false, false, false, null, true),
            // Raw-form checks.
            Row("", false, false, false, null, true),
            Row(" https://$yt", false, false, false, null, true),
            Row("https://$yt ", false, false, false, null, true),
            Row("https://$yt\n", false, false, false, null, true),
            Row("https://www.you\u0000tube.com/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            Row("https://www.youtube.com\t/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            // Authority checks.
            Row("https:///watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            Row("https://user@$yt", false, false, false, "https://user@$yt", true),
            Row("https://user:pass@$yt", false, false, false, "https://user:pass@$yt", true),
            Row(
                "https://bsky.app%40www.youtube.com/watch?v=dQw4w9WgXcQ",
                false,
                false,
                false,
                "https://bsky.app%40www.youtube.com/watch?v=dQw4w9WgXcQ",
                true,
            ),
            Row(
                "https://www.youtube.com%2Fevil.com/watch?v=dQw4w9WgXcQ",
                false,
                false,
                false,
                "https://www.youtube.com%2Fevil.com/watch?v=dQw4w9WgXcQ",
                true,
            ),
            Row("https://evil.com\\@www.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            Row("https://www.youtube.com\\evil.com/watch?v=dQw4w9WgXcQ", false, false, false, null, true),
            // Port policy.
            Row(
                "https://www.youtube.com:8443/watch?v=dQw4w9WgXcQ",
                false,
                false,
                false,
                "https://www.youtube.com:8443/watch?v=dQw4w9WgXcQ",
                false,
            ),
            Row(
                "https://www.youtube.com:80/watch?v=dQw4w9WgXcQ",
                false,
                false,
                false,
                "https://www.youtube.com:80/watch?v=dQw4w9WgXcQ",
                false,
            ),
            // Strict DNS host policy.
            Row("https://-bad.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, "https://-bad.youtube.com/watch?v=dQw4w9WgXcQ", false),
            Row("https://a_b.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, "https://a_b.youtube.com/watch?v=dQw4w9WgXcQ", false),
            Row("https://www.youtube.com./watch?v=dQw4w9WgXcQ", false, false, false, "https://www.youtube.com./watch?v=dQw4w9WgXcQ", false),
            Row("https://$longHost/watch?v=dQw4w9WgXcQ", false, false, false, "https://$longHost/watch?v=dQw4w9WgXcQ", false),
            Row("https://localhost/watch?v=dQw4w9WgXcQ", false, false, false, "https://localhost/watch?v=dQw4w9WgXcQ", false),
            // Host allowlists (not part of shared validation, pinned as context).
            Row("https://evil-youtube.com/watch?v=dQw4w9WgXcQ", false, false, false, "https://evil-youtube.com/watch?v=dQw4w9WgXcQ", false),
            Row("https://bsky.app/profile/alice.bsky.social", false, true, false, "https://bsky.app/profile/alice.bsky.social", false),
        )

    @Test
    fun `all four URL helpers keep their recorded accept and reject decisions`() {
        val youtubeParams = EmbedPlayerParser.parse("https://$yt")!!
        val mismatches =
            rows.mapNotNull { row ->
                val actual =
                    Row(
                        url = row.url,
                        embedParse = EmbedPlayerParser.parse(row.url) != null,
                        embedPlayer = EmbedWebViewPolicy.isAllowedPlayerUri(row.url, EmbedPlayerSource.YOUTUBE),
                        embedNav = EmbedWebViewPolicy.shouldAllowNavigation(Uri.parse(row.url), youtubeParams),
                        browser = InAppBrowser.parseAllowedUri(row.url)?.toString(),
                        warn = LinkWarningHelper.linkRequiresWarning(row.url),
                    )
                if (actual == row) null else "expected $row\n  actual $actual"
            }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
    }
}
