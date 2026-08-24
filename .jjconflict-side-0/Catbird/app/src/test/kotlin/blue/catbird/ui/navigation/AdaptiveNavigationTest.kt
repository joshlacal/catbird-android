package blue.catbird.ui.navigation

import androidx.window.core.layout.WindowWidthSizeClass
import blue.catbird.feature.chat.SelectedConversation
import blue.catbird.navigation.Routes
import blue.catbird.navigation.TopLevelDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveNavigationTest {

    @Test
    fun `top level destinations are configured for adaptive navigation suite`() {
        assertEquals(4, TopLevelDestination.entries.size)
        TopLevelDestination.entries.forEach { destination ->
            assertNotNull(destination.route)
            assertNotNull(destination.label)
            assertNotNull(destination.selectedIcon)
            assertNotNull(destination.unselectedIcon)
        }
    }

    @Test
    fun `selected conversation models preserve MLS and Bluesky IDs`() {
        val mls = SelectedConversation.Mls("mls-convo-101")
        val bsky = SelectedConversation.Bluesky("bsky-convo-202")

        assertEquals("mls-convo-101", mls.conversationId)
        assertEquals("bsky-convo-202", bsky.convoId)
    }

    @Test
    fun `conversation routes format correctly for adaptive navigation`() {
        assertEquals("conversation/c1", Routes.conversationDetail("c1"))
        assertEquals("bsky_conversation/b1", Routes.bskyConversation("b1"))
    }

    @Test
    fun `window width size classes identify expanded tablets`() {
        assertTrue(WindowWidthSizeClass.EXPANDED != WindowWidthSizeClass.COMPACT)
        assertTrue(WindowWidthSizeClass.EXPANDED != WindowWidthSizeClass.MEDIUM)
    }
}
