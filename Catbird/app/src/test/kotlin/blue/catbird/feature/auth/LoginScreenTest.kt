package blue.catbird.feature.auth

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
}
