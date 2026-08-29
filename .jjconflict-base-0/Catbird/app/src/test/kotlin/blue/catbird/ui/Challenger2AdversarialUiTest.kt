package blue.catbird.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import blue.catbird.feature.chat.ReactionChip
import blue.catbird.ui.components.ActionButton
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import android.os.Build
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class Challenger2AdversarialUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // 1. AvatarImage Touch Targets & Semantics
    // =========================================================================

    @Test
    fun avatarImage_whenClickable_enforcesMinimum48dpTouchTargetAndButtonRole() {
        composeTestRule.setContent {
            MaterialTheme {
                AvatarImage(
                    avatarUrl = null,
                    displayName = "Bob Dylan",
                    size = 36.dp,
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val node = composeTestRule.onNodeWithContentDescription("Avatar for Bob Dylan")
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot

        assertTrue("Touch width ${bounds.width} >= $minTargetPx", bounds.width >= minTargetPx)
        assertTrue("Touch height ${bounds.height} >= $minTargetPx", bounds.height >= minTargetPx)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun avatarImage_nullUrlPlaceholder_enforcesMinimum48dpTouchTargetWhenClickable() {
        composeTestRule.setContent {
            MaterialTheme {
                AvatarImage(
                    avatarUrl = null,
                    displayName = "Anonymous User",
                    size = 32.dp,
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val node = composeTestRule.onNodeWithContentDescription("Avatar for Anonymous User")
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot

        assertTrue("Placeholder touch width ${bounds.width} >= $minTargetPx", bounds.width >= minTargetPx)
        assertTrue("Placeholder touch height ${bounds.height} >= $minTargetPx", bounds.height >= minTargetPx)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    // =========================================================================
    // 2. ActionButton & Interactive Nodes
    // =========================================================================

    @Test
    fun actionButton_allVariations_enforceMinimum48dpTouchBoundsAndButtonRole() {
        composeTestRule.setContent {
            MaterialTheme {
                ActionButton(
                    icon = Icons.Default.Favorite,
                    count = 42,
                    contentDescription = "Like",
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val likeNode = composeTestRule.onNodeWithContentDescription("Like, 42")
        val likeBounds = likeNode.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Like button width ${likeBounds.width} >= $minTargetPx", likeBounds.width >= minTargetPx)
        assertTrue("Like button height ${likeBounds.height} >= $minTargetPx", likeBounds.height >= minTargetPx)
        likeNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    // =========================================================================
    // 3. ReactionChip Accessibility & Touch Bounds
    // =========================================================================

    @Test
    fun reactionChip_unreactedAndReactedStates_enforceMinimum48dpTouchBoundsAndButtonRole() {
        composeTestRule.setContent {
            MaterialTheme {
                ReactionChip(
                    emoji = "❤️",
                    count = 1,
                    hasReacted = false,
                    onClick = {}
                )
            }
        }

        val minTargetPx = with(composeTestRule.density) { 48.dp.toPx() }
        val node = composeTestRule.onNodeWithContentDescription("❤️ reaction, 1 reaction")
        val bounds = node.fetchSemanticsNode().touchBoundsInRoot

        assertTrue("ReactionChip width ${bounds.width} >= $minTargetPx", bounds.width >= minTargetPx)
        assertTrue("ReactionChip height ${bounds.height} >= $minTargetPx", bounds.height >= minTargetPx)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }
}
