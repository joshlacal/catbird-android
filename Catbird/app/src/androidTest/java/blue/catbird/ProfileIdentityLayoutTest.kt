package blue.catbird

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.domain.model.ActivitySubscription
import blue.catbird.domain.model.ProfileView
import blue.catbird.feature.profile.SubscribeActivitySheet
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.ProfileRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProfileIdentityLayoutTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun compactFollowBack() = checkProfile(320, 2f, LayoutDirection.Ltr)

    @Test
    fun compactFollowBackRtl() = checkProfile(320, 2f, LayoutDirection.Rtl)

    @Test
    fun phoneFollowBack() = checkProfile(400, 1f, LayoutDirection.Ltr)

    private fun checkProfile(
        width: Int,
        scale: Float,
        direction: LayoutDirection,
    ) {
        val events = mutableListOf<String>()
        val profile = ProfileView("did:example:alice", "alice.bsky.social", "Alice", null, "Builder", isFollowedBy = true)
        ui.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalLayoutDirection provides direction,
            ) {
                CatbirdTheme(darkTheme = direction == LayoutDirection.Rtl) {
                    Surface(modifier = Modifier.width(width.dp)) {
                        ProfileRow(
                            profile = profile,
                            onClick = { events.add("open") },
                            onToggleFollow = { events.add("follow") },
                        )
                    }
                }
            }
        }
        captureExpressiveScreen("profile-$width-$direction", ui.onRoot())
        for (label in listOf("Alice", "@alice.bsky.social", "Follows you", "Builder", "Follow back")) {
            val results = mutableListOf<TextLayoutResult>()
            ui
                .onNodeWithText(label, useUnmergedTree = true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            assertEquals(label, 1, results.single().lineCount)
            assertFalse(label, results.single().isLineEllipsized(0))
            assertEquals(label, label.length, results.single().getLineEnd(0, visibleEnd = true))
        }
        val identity = ui.onNodeWithText("@alice.bsky.social")
        val follow = ui.onNodeWithText("Follow back")
        for (item in listOf(identity, follow)) {
            item.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        val a = identity.fetchSemanticsNode().touchBoundsInRoot
        val b = follow.fetchSemanticsNode().touchBoundsInRoot
        val gap = maxOf(b.top - a.bottom, b.left - a.right, a.left - b.right)
        assertTrue(gap >= with(ui.density) { 8.dp.roundToPx() })
        follow.performTouchInput { click() }
        identity.performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf("follow", "open"), events) }
    }

    @Test
    fun subscriptionSwitchesHaveSeparateTapAreas() {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                CatbirdTheme {
                    SubscribeActivitySheet(
                        handle = "alice.bsky.social",
                        currentSubscription = ActivitySubscription(post = true, reply = false),
                        onDismiss = {},
                        onSave = {},
                    )
                }
            }
        }
        val switches = ui.onAllNodes(isToggleable()).assertCountEquals(2)
        switches[0].assertContentDescriptionEquals("Posts by @alice.bsky.social")
        switches[1].assertContentDescriptionEquals("Replies by @alice.bsky.social")
        val posts = switches[0].assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
        val replies = switches[1].assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
        val gap = replies.touchBoundsInRoot.top - posts.touchBoundsInRoot.bottom
        assertTrue(gap >= with(ui.density) { 8.dp.roundToPx() })
        captureExpressiveScreen("activity-switches", ui.onNode(isDialog()))
    }
}
