package blue.catbird.util

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class InAppBrowserAndLinkWarningTest {

    private class RecordingContext(base: Context) : ContextWrapper(base) {
        val launchedIntents = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            launchedIntents += intent
        }

        override fun startActivity(intent: Intent, options: Bundle?) {
            launchedIntents += intent
        }
    }

    private val appContext = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `InAppBrowser allows https, http, mailto, tel including uppercase schemes`() {
        val allowed = listOf(
            "https://bsky.app/profile/alice.bsky.social" to "https",
            "HTTPS://CATBIRD.BLUE/oauth/authorize" to "https",
            "http://example.com/legacy" to "http",
            "HTTP://localhost:2583/xrpc" to "http",
            "mailto:support@catbird.blue" to "mailto",
            "MAILTO:Support@Catbird.Blue" to "mailto",
            "tel:+15551234567" to "tel",
            "TEL:5551234" to "tel",
        )
        for ((url, expectedScheme) in allowed) {
            val parsed = InAppBrowser.parseAllowedUri(url)
            assertNotNull("Expected '$url' to be allowed", parsed)
            assertEquals(expectedScheme, parsed!!.scheme)

            val ctx = RecordingContext(appContext)
            InAppBrowser.openUrl(ctx, url, useInApp = false)
            assertEquals("Expected 1 launched intent for '$url'", 1, ctx.launchedIntents.size)
            val intent = ctx.launchedIntents.single()
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(expectedScheme, intent.data?.scheme)
            if (expectedScheme == "http" || expectedScheme == "https") {
                assertTrue(
                    "HTTP(S) fallback intent must carry CATEGORY_BROWSABLE",
                    intent.hasCategory(Intent.CATEGORY_BROWSABLE),
                )
            }
        }
    }

    @Test
    fun `InAppBrowser rejects disallowed, scheme-less, empty-host, and whitespace-padded URIs without launching activity`() {
        val rejected = listOf(
            "blue.catbird://conversation/convo-1",
            "intent://scan/#Intent;scheme=zxing;package=com.example;end",
            "file:///data/data/blue.catbird/shared_prefs/catbird_auth_prefs.xml",
            "content://blue.catbird.fileprovider/shared/secret.png",
            "javascript://bsky.app/%0aalert(1)",
            "javascript:alert(1)",
            "market://details?id=com.evil.app",
            "sms:+15551234567",
            "data:text/html,<script>alert(1)</script>",
            "android-app://blue.catbird/https/bsky.app",
            "bsky.app/profile/alice",
            "/relative/path",
            "#fragment",
            "",
            "   ",
            " https://bsky.app",
            "https://bsky.app ",
            "https://",
            "http:///no-host",
            "https:bsky.app",
            "https://evil.com\\@bsky.app/login",
            "https://bsky.app\\@evil.com/login",
            "mailto:",
            "tel:   ",
            "https://bsky.app\nnewline",
        )
        for (badUrl in rejected) {
            assertNull("Expected '$badUrl' to be rejected by parseAllowedUri", InAppBrowser.parseAllowedUri(badUrl))

            val ctx = RecordingContext(appContext)
            InAppBrowser.openUrl(ctx, badUrl, useInApp = true)
            InAppBrowser.openUrl(ctx, badUrl, useInApp = false)
            assertTrue(
                "Disallowed URI '$badUrl' must not launch any Activity",
                ctx.launchedIntents.isEmpty(),
            )
        }
    }

    @Test
    fun `LinkWarningHelper flags disallowed schemes and bypasses while permitting safe HTTP(S), mailto, and tel`() {
        // Safe links
        assertFalse(LinkWarningHelper.linkRequiresWarning("https://bsky.app/profile/alice", "bsky.app"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("HTTPS://catbird.blue/support", "catbird.blue"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("http://example.com/page", "example.com"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("https://example.com/page", "Read more"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("mailto:help@catbird.blue"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("MAILTO:help@catbird.blue"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("tel:+15551234567"))
        assertFalse(LinkWarningHelper.linkRequiresWarning("TEL:+15551234567"))

        // Spoofed label vs target domain
        assertTrue(LinkWarningHelper.linkRequiresWarning("https://evil.example/login", "bsky.app"))
        assertTrue(LinkWarningHelper.linkRequiresWarning("https://evil.example/login", "HTTPS://bsky.app"))

        // Non-HTTP(S) schemes MUST require warning even when host looks trusted
        val unsafeTargets = listOf(
            "javascript://bsky.app/%0aalert(1)",
            "blue.catbird://bsky.app/conversation/1",
            "intent://bsky.app/#Intent;end",
            "file://bsky.app/etc/passwd",
            "market://details?id=com.evil",
            "sms:+15551234567",
            "#anchor-bypass",
            "/relative-bypass",
            " https://bsky.app",
            "https://bsky.app ",
            "https://",
            "mailto:",
            "tel:",
            "https://evil.com%40bsky.app/login",
            "https://evil.com\\@bsky.app/login",
            "https://bsky.app\\@evil.com/login",
            "https://user:pass@bsky.app/login",
        )
        for (target in unsafeTargets) {
            assertTrue(
                "Unsafe target '$target' must require warning",
                LinkWarningHelper.linkRequiresWarning(target),
            )
        }
    }
}
