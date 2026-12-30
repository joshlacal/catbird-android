package blue.catbird.feature.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.theme.CatbirdTheme
import blue.catbird.theme.DarkThemeMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class AccountSwitcherSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val alice =
        Account(
            did = "did:plc:alice",
            handle = "alice.bsky.social",
        )
    private val bob =
        Account(
            did = "did:plc:bob",
            handle = "bob.bsky.social",
        )

    @Test
    fun `exposes selectableGroup semantics, displayName above handle with fallback, and 48dp Add button`() {
        var selectedDid: String? = null
        var addClicked = 0

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                AccountSwitcherSheetContent(
                    uiState =
                        AccountSwitcherUiState(
                            accounts = listOf(alice, bob),
                            currentDid = alice.did,
                            displayNames = mapOf(alice.did to "Alice Lin"),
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

    @Test
    fun `switching progress disables rows and add button and shows switching indicator`() {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                AccountSwitcherSheetContent(
                    uiState =
                        AccountSwitcherUiState(
                            accounts = listOf(alice, bob),
                            currentDid = alice.did,
                            displayNames = mapOf(alice.did to "Alice Lin"),
                            switchingDid = bob.did,
                        ),
                    onSelectAccount = {},
                    onRetry = {},
                    onAddAccount = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("Switching account").assertIsDisplayed()
        composeTestRule.onNodeWithText("Alice Lin").assertIsNotEnabled()
        composeTestRule.onNodeWithText("@bob.bsky.social").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("account_switcher_add_button").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `sheet separates successful switch, dismiss, retry, and add account callbacks`() {
        val accounts = MutableStateFlow(listOf(alice, bob))
        val currentDid = MutableStateFlow<String?>(alice.did)
        val accountManager =
            mockk<AccountManager>(relaxed = true).also {
                every { it.accounts } returns accounts
                every { it.currentDid } returns currentDid
            }
        var gate = CompletableDeferred<Result<Unit>>()
        val viewModel =
            AccountSwitcherViewModel(
                accountManager = accountManager,
                switchAction = AccountSwitchAction { gate.await() },
            )
        val events = mutableListOf<String>()

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                AccountSwitcherSheet(
                    onDismiss = { events += "dismiss" },
                    onAddAccount = { events += "add" },
                    onAccountSwitched = { events += "switched" },
                    knownDisplayNames = mapOf(alice.did to "Alice Lin"),
                    viewModel = viewModel,
                )
            }
        }

        // Active account displays its local name above @handle; inactive account falls back to saved @handle
        composeTestRule.onNodeWithText("Alice Lin").assertIsDisplayed()
        composeTestRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed()
        composeTestRule.onNodeWithText("@bob.bsky.social").assertIsDisplayed()

        // Tapping current account only dismisses without firing onAccountSwitched
        composeTestRule.onNodeWithText("Alice Lin").performClick()
        assertEquals(listOf("dismiss"), events)
        events.clear()

        // Tapping Add another account fires dismiss then add without onAccountSwitched
        composeTestRule.onNodeWithTag("account_switcher_add_button").performClick()
        assertEquals(listOf("dismiss", "add"), events)
        events.clear()

        // Switching to Bob shows progress, keeps sheet open on failure, then retries and fires switched before dismiss
        composeTestRule.onNodeWithText("@bob.bsky.social").performClick()
        composeTestRule.onNodeWithContentDescription("Switching account").assertIsDisplayed()
        composeTestRule.onNodeWithTag("account_switcher_add_button").assertIsNotEnabled()
        assertEquals(emptyList<String>(), events)

        gate.complete(Result.failure(IllegalStateException("network down")))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(AccountSwitcherViewModel.SWITCH_FAILED_MESSAGE).assertIsDisplayed()
        assertEquals(emptyList<String>(), events)

        gate = CompletableDeferred()
        composeTestRule
            .onNodeWithText("Try again")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.onNodeWithContentDescription("Switching account").assertIsDisplayed()

        gate.complete(Result.success(Unit))
        composeTestRule.waitForIdle()
        assertEquals(listOf("switched", "dismiss"), events)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `opening switcher without knownDisplayNames falls back to saved handles for both accounts`() {
        val accounts = MutableStateFlow(listOf(alice, bob))
        val currentDid = MutableStateFlow<String?>(alice.did)
        val accountManager =
            mockk<AccountManager>(relaxed = true).also {
                every { it.accounts } returns accounts
                every { it.currentDid } returns currentDid
            }
        var switchCalls = 0
        val viewModel =
            AccountSwitcherViewModel(
                accountManager = accountManager,
                switchAction =
                    AccountSwitchAction {
                        switchCalls++
                        Result.success(Unit)
                    },
            )

        composeTestRule.setContent {
            CatbirdTheme(darkTheme = true, darkThemeMode = DarkThemeMode.TrueBlack, dynamicColor = false) {
                AccountSwitcherSheet(
                    onDismiss = {},
                    onAddAccount = {},
                    onAccountSwitched = {},
                    viewModel = viewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("@alice.bsky.social").assertIsDisplayed().assertIsSelected()
        composeTestRule.onNodeWithText("@bob.bsky.social").assertIsDisplayed().assertIsNotSelected()
        assertEquals(emptyMap<String, String>(), viewModel.uiState.value.displayNames)
        assertEquals(0, switchCalls)
    }
}
