package blue.catbird.feature.settings.privacy

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import blue.catbird.util.InAppBrowser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppPasswordsInfoRowTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private class RecordingContext(
        base: Context,
    ) : ContextWrapper(base) {
        val launchedIntents = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            launchedIntents += intent
        }

        override fun startActivity(
            intent: Intent,
            options: Bundle?,
        ) {
            launchedIntents += intent
        }
    }

    @Test
    fun manageUrl_passesExternalLinkAllowlist_andTargetsBskyAppPasswordSettings() {
        val uri = InAppBrowser.parseAllowedUri(AppPasswordLinks.MANAGE_URL)
        assertNotNull("manage URL must pass the external-link allowlist", uri)
        assertEquals("https", uri!!.scheme)
        assertEquals("bsky.app", uri.host)
        assertEquals("/settings/app-passwords", uri.path)
    }

    @Test
    fun manageUrl_opensBrowsableViewIntent() {
        val ctx = RecordingContext(ApplicationProvider.getApplicationContext())
        InAppBrowser.openUrl(ctx, AppPasswordLinks.MANAGE_URL, useInApp = false)
        val intent = ctx.launchedIntents.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(AppPasswordLinks.MANAGE_URL, intent.data.toString())
    }

    @Test
    fun row_isAnnouncedAsButtonWithActionLabel_andClickOpensManagePage() {
        var opened = 0
        composeTestRule.setContent {
            MaterialTheme {
                AppPasswordsInfoRow(onOpenManagePage = { opened++ })
            }
        }

        val node = composeTestRule.onNodeWithText(APP_PASSWORDS_ROW_TITLE, useUnmergedTree = false)
        node.assertExists()
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        node.assert(
            SemanticsMatcher("onClick label") {
                SemanticsActions.OnClick in it.config &&
                    it.config[SemanticsActions.OnClick].label == APP_PASSWORDS_ROW_ACTION_LABEL
            },
        )
        node.performClick()
        composeTestRule.runOnIdle { assertEquals(1, opened) }
    }
}
