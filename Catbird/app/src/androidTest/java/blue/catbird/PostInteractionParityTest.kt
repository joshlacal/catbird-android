package blue.catbird

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.PostCard
import blue.catbird.ui.components.PostCardData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PostInteractionParityTest {
    @get:Rule
    val ui = createComposeRule()

    @Test
    fun compactPostUsesWholeWidthForActionsWithoutShrinkingTargets() {
        val post =
            PostCardData(
                authorName = "Robin",
                authorHandle = "robin.test",
                authorAvatarUrl = null,
                authorDid = "did:plc:robin",
                text = "Spring migration",
            )
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 1f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(Modifier.width(320.dp)) {
                        PostCard(post = post, onBookmarkClick = {})
                    }
                }
            }
        }

        val targets = listOf("Reply", "Repost", "Like", "Bookmark", "Share")
        val bounds = targets.map { ui.onNodeWithContentDescription(it).getUnclippedBoundsInRoot() }
        for (target in bounds) {
            assertTrue("Target $target", target.width >= 47.5.dp && target.height >= 47.5.dp)
            assertEquals(bounds.first().top, target.top)
        }
        for ((first, second) in bounds.zipWithNext()) {
            assertTrue("Action gap", second.left - first.right >= 7.5.dp)
        }
        assertEquals(16f, bounds.first().left.value, 0.5f)
        assertEquals(304f, bounds.last().right.value, 0.5f)
    }

    @Test
    fun compactPostAtDoubleFontScaleWrapsReachableActionsWithGapsAndHonorsReplyGate() {
        var bookmarks = 0
        val post =
            PostCardData(
                authorName = "Robin",
                authorHandle = "robin.test",
                authorAvatarUrl = null,
                authorDid = "did:plc:robin",
                text = "Spring migration",
                likeCount = 99,
                repostCount = 99,
                replyCount = 99,
                viewerReplyDisabled = true,
            )
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                CatbirdTheme(dynamicColor = false) {
                    Box(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                        PostCard(post = post, onBookmarkClick = { bookmarks++ })
                    }
                }
            }
        }

        captureExpressiveScreen("feed-post-large-type", ui.onRoot())
        val descriptions = listOf("Reply, 99", "Repost, 99", "Like, 99", "Bookmark", "Share")
        val bounds =
            descriptions.map { label ->
                val node = ui.onNodeWithContentDescription(label)
                node.getUnclippedBoundsInRoot().also { rect ->
                    assertTrue("$label has a ${rect.width} × ${rect.height} target", rect.width >= 47.5.dp && rect.height >= 47.5.dp)
                    assertTrue("$label fits the compact screen", rect.left >= 0.dp && rect.right <= 320.5.dp)
                }
            }
        for ((first, second) in bounds.zipWithNext()) {
            val gap = if (second.top >= first.bottom) second.top - first.bottom else second.left - first.right
            assertTrue("Adjacent action gap is $gap", gap >= 7.5.dp)
        }
        assertTrue("Actions wrap onto another line", bounds.last().top > bounds.first().top)
        for (label in listOf("More options", "Avatar for Robin")) {
            val target = ui.onNodeWithContentDescription(label).getUnclippedBoundsInRoot()
            assertTrue(label, target.width >= 47.5.dp && target.height >= 47.5.dp)
        }
        ui.onNodeWithContentDescription("Reply, 99").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Bookmark").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(1, bookmarks) }
    }
}
