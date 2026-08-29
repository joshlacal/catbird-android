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
import blue.catbird.feature.chat.ReactionChip
import blue.catbird.ui.components.ActionButton
import blue.catbird.ui.components.AvatarImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TouchTargetSemanticsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun avatarImage_whenClickable_enforcesMinimum48dpTouchTarget() {
        composeTestRule.setContent {
            MaterialTheme {
                AvatarImage(
                    avatarUrl = null,
                    displayName = "Alice",
                    size = 32.dp,
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val node = composeTestRule.onNodeWithContentDescription("Avatar for Alice")
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Touch width ${bounds.width} >= $minTargetPx", bounds.width >= minTargetPx)
        assertTrue("Touch height ${bounds.height} >= $minTargetPx", bounds.height >= minTargetPx)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun postCard_actionButton_enforcesMinimum48dpTouchTarget() {
        composeTestRule.setContent {
            MaterialTheme {
                ActionButton(
                    icon = Icons.Default.Favorite,
                    count = 5,
                    contentDescription = "Like",
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val node = composeTestRule.onNodeWithContentDescription("Like, 5")
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Touch width ${bounds.width} >= $minTargetPx", bounds.width >= minTargetPx)
        assertTrue("Touch height ${bounds.height} >= $minTargetPx", bounds.height >= minTargetPx)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun reactionChip_enforcesMinimum48dpTouchTargetAndButtonRole() {
        composeTestRule.setContent {
            MaterialTheme {
                ReactionChip(
                    emoji = "👍",
                    count = 3,
                    hasReacted = true,
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val node = composeTestRule.onNodeWithContentDescription("👍 reaction, 3 reactions, reacted")
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Touch width ${bounds.width} >= $minTargetPx", bounds.width >= minTargetPx)
        assertTrue("Touch height ${bounds.height} >= $minTargetPx", bounds.height >= minTargetPx)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }
}
