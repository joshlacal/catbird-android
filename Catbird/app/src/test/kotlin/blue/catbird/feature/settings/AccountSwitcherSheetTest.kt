package blue.catbird.feature.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.data.auth.Account
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AccountSwitcherSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `exposes selectableGroup semantics, displayName above handle with fallback, and 48dp Add button`() {
        var selectedDid: String? = null
        var addClicked = 0
        val alice =
            Account(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                displayName = "Alice Lin",
            )
        val bob =
            Account(
                did = "did:plc:bob",
                handle = "bob.bsky.social",
                displayName = null,
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                AccountSwitcherSheetContent(
                    uiState =
                        AccountSwitcherUiState(
                            accounts = listOf(alice, bob),
                            currentDid = alice.did,
                        ),
                    onSelectAccount = { selectedDid = it.did },
                    onRetry = {},
                    onAddAccount = { addClicked++ },
                )
            }
        }

        // LazyColumn exposes TalkBack radio-group semantics
        composeTestRule
            .onNodeWithTag("account_switcher_list")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        // Display name shown above @handle when available
        composeTestRule.onNodeWithText("Alice Lin").assertIsDisplayed()
        composeTestRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed()

        // Falls back to @handle when displayName is null
        composeTestRule.onNodeWithText("@bob.bsky.social").assertIsDisplayed()

        // RadioButton role & selection semantics
        composeTestRule
            .onNodeWithText("Alice Lin")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        composeTestRule
            .onNodeWithText("@bob.bsky.social")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsNotSelected()
            .performClick()

        assertEquals("did:plc:bob", selectedDid)

        // Add another account button meets 48 dp minimum touch target
        composeTestRule
            .onNodeWithTag("account_switcher_add_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, addClicked)
    }
}
