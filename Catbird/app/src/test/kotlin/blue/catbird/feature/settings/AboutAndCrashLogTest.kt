package blue.catbird.feature.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import blue.catbird.theme.CatbirdTheme
import blue.catbird.util.LocalCrashLogStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AboutAndCrashLogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun crashLogStore_stripsExceptionMessagesAndDelegatesToPreviousHandler() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val crashFile = File(context.cacheDir, "test_crash_logs/last_crash.txt")
        crashFile.delete()

        var delegated = false
        val previous = Thread.UncaughtExceptionHandler { _, _ -> delegated = true }
        val handler = LocalCrashLogStore.createDelegatingHandler(crashFile, previous)

        val sensitiveCause = IllegalArgumentException("secret_token_abc123 for @alice.bsky.social")
        val top = IllegalStateException("Bearer topsecret_jwt", sensitiveCause)
        handler.uncaughtException(Thread.currentThread(), top)

        assertTrue("Previous uncaught exception handler must still be invoked", delegated)
        assertTrue("Crash file must be created", crashFile.isFile)

        val text = crashFile.readText()
        assertTrue(text.contains("java.lang.IllegalStateException"))
        assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException"))
        assertFalse("Must never leak exception message tokens", text.contains("topsecret_jwt"))
        assertFalse("Must never leak exception message handles", text.contains("alice.bsky.social"))
        assertFalse("Must never leak secret strings", text.contains("secret_token_abc123"))

        crashFile.delete()
    }

    @Test
    fun aboutScreen_rendersHelpSupportSupporterCardAndOpensConfiguredUrl() {
        val opened = mutableListOf<String>()
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                opened.add(uri)
            }
        }

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                    AboutScreen(
                        onBack = {},
                        supporterUrl = SupportLinks.SUPPORTER_WEB_URL,
                    )
                }
            }
        }

        composeRule.onNodeWithText("Help & About").assertIsDisplayed()
        composeRule.onNodeWithText("Support Catbird on the web").performClick()
        assertEquals(listOf(SupportLinks.SUPPORTER_WEB_URL), opened)

        val list = composeRule.onNode(hasScrollAction())
        list.performScrollToNode(hasText("Catbird Support"))
        composeRule.onNodeWithText("Catbird Support").assertExists()
        list.performScrollToNode(hasText("Bluesky Help Center"))
        composeRule.onNodeWithText("Bluesky Help Center").assertExists()
        list.performScrollToNode(hasText("Contact Bluesky Support"))
        composeRule.onNodeWithText("Contact Bluesky Support").assertExists()
        list.performScrollToNode(hasText("Bluesky Network Status"))
        composeRule.onNodeWithText("Bluesky Network Status").assertExists()
        list.performScrollToNode(hasText("Report a Bug"))
        composeRule.onNodeWithText("Report a Bug").performClick()
        assertEquals(listOf(SupportLinks.SUPPORTER_WEB_URL, SupportLinks.REPORT_BUG), opened)
    }

    @Test
    fun aboutScreen_hidesSupporterSectionWhenUrlBlankAndCatchesUriErrors() {
        val failingUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                throw IllegalStateException("No browser installed")
            }
        }

        composeRule.setContent {
            CatbirdTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalUriHandler provides failingUriHandler) {
                    AboutScreen(
                        onBack = {},
                        supporterUrl = "",
                    )
                }
            }
        }

        composeRule.onNodeWithText("Support Catbird on the web").assertDoesNotExist()
        // Tapping an outbound link when no browser is installed must not crash
        composeRule.onNodeWithText("Catbird Support").performClick()
        composeRule.onNodeWithText("Help & About").assertIsDisplayed()
    }
}
