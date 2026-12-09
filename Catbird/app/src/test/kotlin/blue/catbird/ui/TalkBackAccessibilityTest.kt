package blue.catbird.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import blue.catbird.feature.chat.components.QuotedParentChip
import blue.catbird.ui.components.ActionButton
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TalkBackAccessibilityTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun actionButton_announcesFormattedCountAndActionName() {
        composeTestRule.setContent {
            MaterialTheme {
                ActionButton(
                    icon = Icons.Default.Favorite,
                    count = 1420,
                    contentDescription = "Repost",
                    onClick = {}
                )
            }
        }

        val node = composeTestRule.onNodeWithContentDescription("Repost, 1.4K")
        node.assertExists()
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun quotedParentChip_announcesQuotedSenderAndSnippetWithButtonRole() {
        composeTestRule.setContent {
            MaterialTheme {
                QuotedParentChip(
                    senderName = "Bob",
                    preview = "Meeting at 3pm",
                    isUnavailable = false,
                    maxWidth = 200.dp,
                    onClick = {}
                )
            }
        }

        val node = composeTestRule.onNodeWithContentDescription("Replying to Bob: Meeting at 3pm")
        node.assertExists()
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }
}
