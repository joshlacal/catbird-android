package blue.catbird.feature.auth

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import blue.catbird.data.auth.AuthRepository
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoginScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `incomplete wipe notice renders on sign-in screen and dismiss invokes callback`() {
        var dismissed = 0
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState = LoginUiState(localWipeIncomplete = true),
                    onSubmit = {},
                    onDismissLocalWipeNotice = { dismissed++ },
                )
            }
        }

        composeTestRule
            .onNodeWithText(AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription("Dismiss")
            .assertIsDisplayed()
            .performClick()

        assertEquals(1, dismissed)
    }

    @Test
    fun `incomplete wipe notice is hidden when localWipeIncomplete is false`() {
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState = LoginUiState(localWipeIncomplete = false),
                    onSubmit = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText(AuthRepository.LOCAL_WIPE_INCOMPLETE_MESSAGE)
            .assertDoesNotExist()
    }

    @Test
    fun `create account mode renders featured providers and disables continue for invalid custom PDS`() {
        var cancelled = 0
        composeTestRule.setContent {
            MaterialTheme {
                LoginContent(
                    uiState = LoginUiState(
                        isAddingAccount = true,
                        mode = LoginMode.CREATE_ACCOUNT,
                        selectedProvider = AccountProvider.Custom,
                        customPdsUrl = "http://invalid.example",
                        customPdsError = "Enter a valid HTTPS server address.",
                    ),
                    onSubmit = {},
                    onCancel = { cancelled++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Add account").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bluesky").assertExists()
        composeTestRule.onNodeWithText("Blacksky").assertExists()
        composeTestRule.onNodeWithText("Eurosky").assertExists()
        composeTestRule.onNodeWithText("Another provider").assertExists()
        composeTestRule.onNodeWithText("Continue").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)
    }
}
