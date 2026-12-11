package blue.catbird.feature.moderation.inbox

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.R
import blue.catbird.captureExpressiveScreen
import blue.catbird.petrel.generated.ToolsOzoneInboxDefsNotificationPreferences
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModerationInboxDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun reportRowAndPaginationRouteIndependently() {
        val target = InboxTarget.Report(42)
        val state =
            ModerationInboxState(
                section = InboxSection.Reports,
                items = listOf(InboxRow("42", R.string.inbox_reported_account, "2026-12-08T09:30:00Z", true, target)),
                cursor = "next",
                loading = false,
                available = true,
            )
        var selected: InboxTarget? = null
        var more = 0
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) { InboxList(state, { selected = it }, { more++ }, {}) }
            }
        }
        compose
            .onNodeWithText("Reported account")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose
            .onNodeWithText("Load more")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.runOnIdle {
            assertEquals(target, selected)
            assertEquals(1, more)
        }
        captureExpressiveScreen("moderation-inbox-reports", compose.onRoot())
    }

    @Test
    fun eachPreferenceHasOneToggleWithItsCurrentServerValue() {
        var prefs by mutableStateOf(ToolsOzoneInboxDefsNotificationPreferences(reports = true, account = false, labels = true))
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    InboxDetailContent(InboxOverlay(detail = InboxDetail.Preferences(prefs), loading = false), {}, { prefs = it }, {}, {})
                }
            }
        }
        compose
            .onNodeWithText("Updates to reports you file")
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithText("Updates to reports you file").assertIsOff()
        compose.onNodeWithText("Account actions and appeals").assertIsOff()
        compose.onNodeWithText("Content labels").assertIsOn()
        captureExpressiveScreen("moderation-inbox-preferences", compose.onRoot())
    }
}
