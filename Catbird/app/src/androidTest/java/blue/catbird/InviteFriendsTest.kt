package blue.catbird

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.feature.profile.invite.InviteFriendsContent
import blue.catbird.feature.profile.invite.InviteIdentity
import blue.catbird.feature.profile.invite.InviteState
import blue.catbird.feature.profile.invite.InviteTheme
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InviteFriendsTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun showsProfileQrAndCanonicalLinkWithSelectableCardTheme() {
        val identity = InviteIdentity("did:plc:reader", "reader.example.com", name = "River Lee")
        var opened: String? = null
        ui.setContent {
            var theme by remember { mutableStateOf(InviteTheme.Day) }
            CatbirdTheme(dynamicColor = false) {
                InviteFriendsContent(InviteState(identity, theme), {}, { opened = it }, { _, selected -> theme = selected })
            }
        }
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasContentDescription("Profile QR code")).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithContentDescription("Profile QR code").assertExists()
        ui.onNodeWithText(identity.url).assertExists()
        ui
            .onNodeWithText(
                "Twilight",
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
            .assertIsSelected()
        ui.onNodeWithText(identity.url).performScrollTo()
        captureExpressiveScreen("invite-friends", ui.onRoot())
        ui.onNodeWithText("Copy link").performScrollTo().performClick()
        ui.onNodeWithText("Link copied").assertExists()
        ui.onNodeWithText("Scan from photo").performScrollTo().assertHeightIsAtLeast(48.dp)
        ui.onNodeWithText("Enter handle manually").performScrollTo().performClick()
        ui.onNodeWithText("Open profile").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("@reader.example.com")
        ui.onNodeWithText("Open profile").performClick()
        ui.runOnIdle { assertEquals("reader.example.com", opened) }
    }
}
